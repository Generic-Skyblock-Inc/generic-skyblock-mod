package dev.gsm.core.net

import dev.gsm.util.nowMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import org.slf4j.LoggerFactory
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.ExecutionException
import java.util.concurrent.Flow
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal enum class ApiFailure { REQUEST, KEY_MALFORMED, KEY_REJECTED, RATE_LIMITED, AUTH_FAILED }

internal sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>
    data object NoKey : ApiResult<Nothing>
    data class Failed(val reason: String, val kind: ApiFailure = ApiFailure.REQUEST) : ApiResult<Nothing>
}

internal inline fun <T, R> ApiResult<T>.then(next: (T) -> ApiResult<R>): ApiResult<R> = when (this) {
    is ApiResult.Ok -> next(value)
    ApiResult.NoKey -> ApiResult.NoKey
    is ApiResult.Failed -> this
}

internal data class MojangProfile(val uuid: String, val name: String)

internal data class HttpReply(val status: Int, val body: String, val headers: Map<String, String>) {
    fun header(name: String): String? = headers[name.lowercase()]
}

internal fun interface HttpTransport {
    fun send(uri: URI, headers: Map<String, String>): HttpReply
}

internal class BodyTooLargeException(limitBytes: Int) : IOException("response body is over $limitBytes bytes")

internal object BoundedBody {
    fun read(input: InputStream, limitBytes: Int): String = String(readBytes(input, limitBytes), StandardCharsets.UTF_8)

    fun readBytes(input: InputStream, limitBytes: Int): ByteArray = input.use { stream ->
        val bytes = stream.readNBytes(limitBytes + 1)
        if (bytes.size > limitBytes) throw BodyTooLargeException(limitBytes)
        bytes
    }

    fun <T> send(
        client: HttpClient,
        request: HttpRequest,
        handler: HttpResponse.BodyHandler<T>,
        limitBytes: Int,
        timeout: Duration = request.timeout().orElseThrow(),
    ): HttpResponse<T> {
        val response = client.sendAsync(request) { info -> LimitedSubscriber(handler.apply(info), limitBytes) }
        try {
            return response.get(timeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            response.cancel(true)
            throw HttpTimeoutException("Response did not complete within $timeout")
        } catch (interrupted: InterruptedException) {
            response.cancel(true)
            throw interrupted
        } catch (failed: ExecutionException) {
            throw failed.cause ?: failed
        }
    }

    private class LimitedSubscriber<T>(
        private val downstream: HttpResponse.BodySubscriber<T>,
        private val limitBytes: Int,
    ) : HttpResponse.BodySubscriber<T> by downstream {
        private lateinit var subscription: Flow.Subscription
        private var remaining = limitBytes.toLong()

        override fun onSubscribe(subscription: Flow.Subscription) {
            this.subscription = subscription
            downstream.onSubscribe(subscription)
        }

        override fun onNext(buffers: List<ByteBuffer>) {
            remaining -= buffers.sumOf { it.remaining().toLong() }
            if (remaining < 0) {
                downstream.onError(BodyTooLargeException(limitBytes))
                subscription.cancel()
            } else {
                downstream.onNext(buffers)
            }
        }
    }
}

internal class JavaHttpTransport : HttpTransport, AutoCloseable {
    private val client = newHttpClient()

    override fun send(uri: URI, headers: Map<String, String>): HttpReply {
        val builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20)).GET()
        for ((name, value) in headers) builder.header(name, value)
        val response = BoundedBody.send(client, builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8), MAX_BODY_BYTES)
        val replyHeaders = response.headers().map().entries
            .mapNotNull { (name, values) -> values.firstOrNull()?.let { name.lowercase() to it } }
            .toMap()
        return HttpReply(response.statusCode(), response.body(), replyHeaders)
    }

    override fun close() = client.shutdownNow()

    private companion object {
        const val MAX_BODY_BYTES = 8 * 1024 * 1024
    }
}

internal object HypixelKey {
    private val shape = Regex("[A-Za-z0-9-]{16,64}")

    sealed interface State {
        data object Missing : State
        data object Malformed : State
        data class Present(val value: String) : State
    }

    fun read(raw: String): State {
        val key = raw.trim()
        return when {
            key.isEmpty() -> State.Missing
            shape.matches(key) -> State.Present(key)
            else -> State.Malformed
        }
    }
}

internal object HypixelRetryPolicy {
    const val MAX_ATTEMPTS = 3
    const val MAX_WAIT_MS = 60_000L
    private const val BASE_BACKOFF_MS = 1_000L

    sealed interface Decision {
        data object Accept : Decision
        data class Retry(val delayMs: Long) : Decision
        data class GiveUp(val reason: String, val kind: ApiFailure = ApiFailure.REQUEST) : Decision
    }

    fun decide(attempt: Int, reply: HttpReply?): Decision {
        val canRetry = attempt < MAX_ATTEMPTS
        if (reply == null) return if (canRetry) Decision.Retry(backoff(attempt)) else Decision.GiveUp("network error")
        return when (reply.status) {
            200 -> Decision.Accept
            429 -> {
                val wait = rateLimitWaitMs(reply) ?: backoff(attempt)
                if (canRetry && wait <= MAX_WAIT_MS) Decision.Retry(wait) else Decision.GiveUp("rate limited", ApiFailure.RATE_LIMITED)
            }
            in 500..599 -> if (canRetry) Decision.Retry(backoff(attempt)) else Decision.GiveUp("HTTP ${reply.status}")
            403 -> Decision.GiveUp(INVALID_KEY, ApiFailure.KEY_REJECTED)
            else -> Decision.GiveUp(cause(reply) ?: "HTTP ${reply.status}")
        }
    }

    const val INVALID_KEY = "invalid API key"

    fun backoff(attempt: Int): Long = BASE_BACKOFF_MS shl (attempt - 1).coerceIn(0, 10)

    fun rateLimitWaitMs(reply: HttpReply): Long? {
        val seconds = reply.header("retry-after")?.trim()?.toLongOrNull()
            ?: reply.header("ratelimit-reset")?.trim()?.toLongOrNull()
            ?: return null
        return seconds.coerceIn(0, Long.MAX_VALUE / 1000) * 1000
    }

    private fun cause(reply: HttpReply): String? = try {
        ((Json.parseToJsonElement(reply.body) as? JsonObject)?.get("cause") as? JsonPrimitive)?.contentOrNull
    } catch (_: IllegalArgumentException) {
        null
    }
}

internal class RateGate(private val clock: () -> Long) {
    private var blockedUntil = Long.MIN_VALUE

    @Synchronized
    fun waitMs(): Long {
        val now = clock()
        if (blockedUntil <= now) return 0
        return (blockedUntil - now).takeIf { it > 0 } ?: Long.MAX_VALUE
    }

    @Synchronized
    fun observe(reply: HttpReply) {
        val remaining = reply.header("ratelimit-remaining")?.trim()?.toIntOrNull()
        val exhausted = reply.status == 429 || remaining != null && remaining <= 0
        if (!exhausted) return
        val wait = HypixelRetryPolicy.rateLimitWaitMs(reply) ?: HypixelRetryPolicy.backoff(1)
        val now = clock()
        val until = if (now > Long.MAX_VALUE - wait) Long.MAX_VALUE else now + wait
        blockedUntil = maxOf(blockedUntil, until)
    }
}

private class ResponseCache(private val maxEntries: Int, private val clock: () -> Long) {
    private class Entry(val value: JsonObject, val storedAt: Long, val authorization: String?)

    private val entries = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > maxEntries
    }

    @Synchronized
    fun get(key: String, maxAgeMs: Long, authorization: String? = null): JsonObject? {
        val entry = entries[key] ?: return null
        if (entry.authorization != authorization || clock() - entry.storedAt !in 0 until maxAgeMs) return null
        return entry.value
    }

    @Synchronized
    fun put(key: String, value: JsonObject, authorization: String? = null) {
        entries[key] = Entry(value, clock(), authorization)
    }

    @Synchronized
    fun clear() = entries.clear()
}

internal class HypixelApi(
    private val apiKey: () -> String,
    private val transport: HttpTransport,
    private val deliver: (Runnable) -> Unit,
    private val clock: () -> Long = ::nowMs,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(HypixelApi::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closed = AtomicBoolean()
    private val cache = ResponseCache(MAX_CACHE_ENTRIES, clock)
    private val hypixelGate = RateGate(clock)
    private val mojangGate = RateGate(clock)
    private val rejectedKey = AtomicReference<String?>()
    private val nextNetworkWarnAt = AtomicLong(Long.MIN_VALUE)

    fun keyState(): HypixelKey.State = HypixelKey.read(apiKey())

    fun <T> fetch(call: suspend HypixelApi.() -> ApiResult<T>, onResult: (ApiResult<T>) -> Unit): Job? {
        if (closed.get()) return null
        return scope.launch {
            val result = try {
                call()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                logger.warn("Hypixel API request failed ({})", error.javaClass.simpleName)
                ApiResult.Failed("unexpected response")
            } catch (error: Throwable) {
                deliverResult(onResult, ApiResult.Failed("unexpected error"))
                throw error
            }
            deliverResult(onResult, result)
        }
    }

    private fun <T> deliverResult(onResult: (ApiResult<T>) -> Unit, result: ApiResult<T>) {
        if (!closed.get()) deliver { if (!closed.get()) onResult(result) }
    }

    suspend fun profiles(uuid: String): ApiResult<JsonObject> =
        if (!uuidShape.matches(uuid)) ApiResult.Failed("invalid uuid")
        else hypixel("/v2/skyblock/profiles", "uuid" to uuid, PROFILE_TTL_MS, authenticated = true)

    suspend fun museum(profileId: String): ApiResult<JsonObject> =
        if (!uuidShape.matches(profileId)) ApiResult.Failed("invalid profile id")
        else hypixel("/v2/skyblock/museum", "profile" to profileId, PROFILE_TTL_MS, authenticated = true)

    suspend fun player(uuid: String, maxAgeMs: Long = PROFILE_TTL_MS): ApiResult<JsonObject> =
        if (!uuidShape.matches(uuid)) ApiResult.Failed("invalid uuid")
        else hypixel("/v2/player", "uuid" to uuid, maxAgeMs, authenticated = true)

    suspend fun skyBlockItems(): ApiResult<JsonObject> =
        hypixel("/v2/resources/skyblock/items", null, RESOURCE_TTL_MS, authenticated = false)

    suspend fun publicSkyBlockItems(): ApiResult<JsonObject> =
        hypixelWithKey("", "/v2/resources/skyblock/items", null, RESOURCE_TTL_MS, authenticated = false)

    suspend fun skyBlockCollections(): ApiResult<JsonObject> =
        hypixelWithKey("", "/v2/resources/skyblock/collections", null, RESOURCE_TTL_MS, authenticated = false)

    suspend fun election(maxAgeMs: Long): ApiResult<JsonObject> =
        hypixelWithKey("", "/v2/resources/skyblock/election", null, maxAgeMs, authenticated = false)

    suspend fun mojangProfile(name: String): ApiResult<MojangProfile> = withKey { lookupProfile(name) }

    private suspend fun lookupProfile(name: String): ApiResult<MojangProfile> {
        if (!nameShape.matches(name)) return ApiResult.Failed("invalid name")
        val path = "/users/profiles/minecraft/$name"
        val cacheKey = "mojang:${name.lowercase()}"
        val cached = cache.get(cacheKey, NAME_TTL_MS)
        val body = cached ?: when (val reply = request(mojangGate, URI.create("$MOJANG$path"), emptyMap())) {
            is Outcome.Body -> reply.json
            is Outcome.NotFound -> return ApiResult.Failed("unknown player $name")
            is Outcome.Error -> return ApiResult.Failed(reply.reason, mojangFailure(reply.kind))
        }
        val id = (body["id"] as? JsonPrimitive)?.contentOrNull?.takeIf(uuidShape::matches)
            ?: return ApiResult.Failed("unknown player $name")
        val exactName = (body["name"] as? JsonPrimitive)?.contentOrNull?.takeIf(nameShape::matches) ?: name
        if (cached == null) cache.put(cacheKey, body)
        return ApiResult.Ok(MojangProfile(SkyBlockProfiles.memberKey(id), exactName))
    }

    private fun mojangFailure(kind: ApiFailure): ApiFailure =
        if (kind == ApiFailure.RATE_LIMITED) ApiFailure.RATE_LIMITED else ApiFailure.REQUEST

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        scope.cancel()
        (transport as? AutoCloseable)?.close()
    }

    private inline fun <T> withKey(call: (String) -> ApiResult<T>): ApiResult<T> = when (val state = keyState()) {
        HypixelKey.State.Missing -> ApiResult.NoKey
        HypixelKey.State.Malformed -> ApiResult.Failed("API key looks wrong", ApiFailure.KEY_MALFORMED)
        is HypixelKey.State.Present ->
            if (state.value == rejectedKey.get()) ApiResult.Failed(HypixelRetryPolicy.INVALID_KEY, ApiFailure.KEY_REJECTED)
            else call(state.value)
    }

    private suspend fun hypixel(
        path: String, parameter: Pair<String, String>?, maxAgeMs: Long, authenticated: Boolean,
    ): ApiResult<JsonObject> = withKey { key -> hypixelWithKey(key, path, parameter, maxAgeMs, authenticated) }

    private suspend fun hypixelWithKey(
        key: String, path: String, parameter: Pair<String, String>?, maxAgeMs: Long, authenticated: Boolean,
    ): ApiResult<JsonObject> {
        val query = parameter?.let { (name, value) -> "?$name=${URLEncoder.encode(value, StandardCharsets.UTF_8)}" }.orEmpty()
        val cacheKey = "hypixel:$path$query"
        val authorization = key.takeIf { authenticated }
        cache.get(cacheKey, maxAgeMs, authorization)?.let { return ApiResult.Ok(it) }
        val headers = if (authenticated) mapOf(KEY_HEADER to key) else emptyMap()
        return when (val outcome = request(hypixelGate, URI.create("$HYPIXEL$path$query"), headers)) {
            is Outcome.Body -> {
                if ((outcome.json["success"] as? JsonPrimitive)?.booleanOrNull != true) ApiResult.Failed("unsuccessful response")
                else ApiResult.Ok(outcome.json.also { cache.put(cacheKey, it, authorization) })
            }
            is Outcome.NotFound -> ApiResult.Failed("not found")
            is Outcome.Error -> {
                if (authenticated && outcome.kind == ApiFailure.KEY_REJECTED) rejectedKey.set(key)
                logger.warn("Hypixel API {} failed: {}", path, outcome.reason)
                ApiResult.Failed(outcome.reason, outcome.kind)
            }
        }
    }

    private sealed interface Outcome {
        data class Body(val json: JsonObject) : Outcome
        data object NotFound : Outcome
        data class Error(val reason: String, val kind: ApiFailure = ApiFailure.REQUEST) : Outcome
    }

    private suspend fun request(gate: RateGate, uri: URI, headers: Map<String, String>): Outcome {
        var attempt = 1
        val waitStarted = clock()
        while (true) {
            if (closed.get()) return Outcome.Error("closed")
            val blocked = gate.waitMs()
            if (blocked > 0) {
                val elapsed = (clock() - waitStarted).coerceAtLeast(0)
                if (blocked > HypixelRetryPolicy.MAX_WAIT_MS - elapsed) return Outcome.Error("rate limited", ApiFailure.RATE_LIMITED)
                pause(blocked)
                continue
            }
            val reply = try {
                runInterruptible(Dispatchers.IO) { transport.send(uri, headers) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (tooLarge: BodyTooLargeException) {
                logNetworkFailure(uri, tooLarge, headers.values)
                return Outcome.Error("response too large")
            } catch (failure: IOException) {
                logNetworkFailure(uri, failure, headers.values)
                null
            }
            if (reply != null) gate.observe(reply)
            if (reply?.status == 204 || reply?.status == 404) return Outcome.NotFound
            when (val decision = HypixelRetryPolicy.decide(attempt, reply)) {
                HypixelRetryPolicy.Decision.Accept -> return parse(reply?.body)
                is HypixelRetryPolicy.Decision.Retry -> {
                    pause(decision.delayMs)
                    attempt++
                }
                is HypixelRetryPolicy.Decision.GiveUp -> {
                    val key = headers[KEY_HEADER]
                    val reason = if (key == null) decision.reason else decision.reason.replace(key, "<redacted>", ignoreCase = true)
                    return Outcome.Error(reason, decision.kind)
                }
            }
        }
    }

    private fun logNetworkFailure(uri: URI, failure: IOException, secrets: Collection<String>) {
        val message = secrets.fold(failure.message.orEmpty()) { text, secret -> text.replace(secret, "<redacted>", ignoreCase = true) }
        val now = clock()
        val next = nextNetworkWarnAt.get()
        if (now >= next && nextNetworkWarnAt.compareAndSet(next, now + NETWORK_WARN_INTERVAL_MS)) {
            logger.warn("Hypixel API request to {}{} failed: {}: {}", uri.host, uri.path, failure.javaClass.simpleName, message)
        } else {
            logger.debug("Hypixel API request to {}{} failed: {}: {}", uri.host, uri.path, failure.javaClass.simpleName, message)
        }
    }

    private fun parse(body: String?): Outcome {
        val json = try {
            body?.let(Json::parseToJsonElement) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }
        return json?.let(Outcome::Body) ?: Outcome.Error("malformed response")
    }

    companion object {
        const val PROFILE_TTL_MS = 5 * 60_000L
        const val RESOURCE_TTL_MS = 60 * 60_000L
        private const val NAME_TTL_MS = 60 * 60_000L
        private const val MAX_CACHE_ENTRIES = 64
        private const val NETWORK_WARN_INTERVAL_MS = 60_000L
        private const val HYPIXEL = "https://api.hypixel.net"
        private const val MOJANG = "https://api.mojang.com"
        internal const val KEY_HEADER = "API-Key"
        private val uuidShape = Regex("[0-9a-fA-F]{32}|[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
        private val nameShape = Regex("[A-Za-z0-9_]{1,16}")

        fun create(apiKey: () -> String, deliver: (Runnable) -> Unit): HypixelApi = HypixelApi(apiKey, JavaHttpTransport(), deliver)
    }
}
