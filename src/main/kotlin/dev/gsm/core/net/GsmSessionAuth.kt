package dev.gsm.core.net

import com.mojang.authlib.exceptions.AuthenticationException
import dev.gsm.util.nowMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import net.minecraft.client.Minecraft
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.HexFormat
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

internal object GsmBackendUrl {
    const val DEFAULT = "https://genericskyblockmod.com"

    fun resolve(): String =
        (System.getProperty("gsm.apiUrl") ?: System.getProperty("gsm.updateUrl") ?: DEFAULT)
            .trim()
            .trimEnd('/')
            .ifEmpty { DEFAULT }
}

internal fun interface GsmHttpTransport {
    fun send(method: String, uri: URI, headers: Map<String, String>, body: String?): HttpReply
}

internal class JavaGsmHttpTransport : GsmHttpTransport, AutoCloseable {
    private val client = newHttpClient()

    override fun send(method: String, uri: URI, headers: Map<String, String>, body: String?): HttpReply {
        val publisher = if (body == null) HttpRequest.BodyPublishers.noBody()
        else HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)
        val builder = HttpRequest.newBuilder(uri)
            .timeout(Duration.ofSeconds(20))
            .method(method, publisher)
        for ((name, value) in headers) builder.header(name, value)
        val response = BoundedBody.send(
            client,
            builder.build(),
            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8),
            MAX_BODY_BYTES,
        )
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

internal data class MinecraftSession(val profileId: UUID?, val username: String, val accessToken: String) {
    override fun toString(): String = "MinecraftSession(profileId=$profileId, username=$username)"
}

internal interface SessionJoiner {
    fun currentSession(): MinecraftSession?
    fun joinServer(profileId: UUID, accessToken: String, serverId: String)
}

internal object MinecraftSessionJoiner : SessionJoiner {
    override fun currentSession(): MinecraftSession {
        val user = Minecraft.getInstance().user
        return MinecraftSession(user.profileId, user.name.orEmpty(), user.accessToken.orEmpty())
    }

    override fun joinServer(profileId: UUID, accessToken: String, serverId: String) {
        Minecraft.getInstance().services().sessionService().joinServer(profileId, accessToken, serverId)
    }
}

internal class GsmRateGate(private val clock: () -> Long) {
    private var blockedUntil = Long.MIN_VALUE

    @Synchronized
    fun isBlocked(): Boolean = clock() < blockedUntil

    @Synchronized
    fun observe(reply: HttpReply) {
        if (reply.status != 429) return
        val now = clock()
        val waitMs = retryAfterMs(reply, now) ?: return
        if (waitMs <= 0) return
        val until = if (now > Long.MAX_VALUE - waitMs) Long.MAX_VALUE else now + waitMs
        blockedUntil = maxOf(blockedUntil, until)
    }

    companion object {
        private const val MAX_RETRY_AFTER_MS = 10 * 60_000L

        fun retryAfterMs(reply: HttpReply, nowMs: Long): Long? {
            val raw = reply.header("retry-after")?.trim() ?: return null
            val seconds = raw.toLongOrNull() ?: try {
                val targetMs = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
                ((targetMs - nowMs) + 999L) / 1000L
            } catch (_: DateTimeParseException) {
                return null
            }
            if (seconds <= 0) return 0L
            return minOf(seconds, MAX_RETRY_AFTER_MS / 1000L) * 1000L
        }
    }
}

internal class GsmSessionAuth(
    private val baseUrl: String,
    private val transport: GsmHttpTransport,
    private val sessionJoiner: SessionJoiner,
    internal val rateGate: GsmRateGate = GsmRateGate(::nowMs),
    private val clock: () -> Long = ::nowMs,
) {
    private class ValidSession(val profileId: UUID, val username: String, val accessToken: String)
    private class CachedToken(val profileId: UUID, val token: String, val expiresAtMs: Long)

    private val logger = LoggerFactory.getLogger(GsmSessionAuth::class.java)
    private val mutex = Mutex()
    private val cached = AtomicReference<CachedToken?>()

    suspend fun token(invalidatedToken: String? = null): ApiResult<String> {
        val session = validateSession() ?: run {
            cached.set(null)
            return ApiResult.Failed(NOT_SIGNED_IN, ApiFailure.AUTH_FAILED)
        }
        if (invalidatedToken == null) {
            cached.get()?.takeIf { isFresh(it, session.profileId, clock()) }?.let { return ApiResult.Ok(it.token) }
        }
        return mutex.withLock {
            val active = validateSession() ?: run {
                cached.set(null)
                return@withLock ApiResult.Failed(NOT_SIGNED_IN, ApiFailure.AUTH_FAILED)
            }
            val current = cached.get()
            if (invalidatedToken != null && current?.token == invalidatedToken) {
                cached.set(null)
            } else if (current != null && isFresh(current, active.profileId, clock())) {
                return@withLock ApiResult.Ok(current.token)
            } else if (current != null && current.profileId != active.profileId) {
                cached.set(null)
            }
            authenticate(active)
        }
    }

    fun invalidate(token: String) {
        val current = cached.get()
        if (current != null && current.token == token) {
            cached.compareAndSet(current, null)
        }
    }

    fun clear() = cached.set(null)

    private fun validateSession(): ValidSession? {
        val session = sessionJoiner.currentSession() ?: return null
        val profileId = session.profileId ?: return null
        val username = session.username.trim()
        val accessToken = session.accessToken.trim()
        if (username.isEmpty() || accessToken.isEmpty() || accessToken == "0") return null
        return ValidSession(profileId, username, accessToken)
    }

    private fun isFresh(token: CachedToken, profileId: UUID, now: Long): Boolean =
        token.profileId == profileId && token.expiresAtMs - now > REFRESH_MARGIN_MS

    private suspend fun authenticate(session: ValidSession): ApiResult<String> {
        val challenge = when (val issued = requestChallenge()) {
            is ApiResult.Ok -> issued.value
            is ApiResult.Failed -> return issued
            ApiResult.NoKey -> return ApiResult.NoKey
        }
        val nonce = newNonce()
        val joined = joinMojangSession(session, joinServerId(nonce, challenge))
        if (joined != null) return joined
        return verifySession(session, challenge, nonce)
    }

    private suspend fun requestChallenge(): ApiResult<String> {
        if (rateGate.isBlocked()) return ApiResult.Failed(RATE_LIMITED, ApiFailure.RATE_LIMITED)
        val uri = parseUri("$baseUrl/api/auth/challenge") ?: return ApiResult.Failed("invalid backend url")
        val reply = sendRequest("POST", uri, mapOf("Accept" to "application/json"), "") ?: return ApiResult.Failed("network error")
        return when (reply) {
            is SendOutcome.TooLarge -> ApiResult.Failed("response too large")
            is SendOutcome.Reply -> when (reply.http.status) {
                200 -> {
                    val json = parseJsonObject(reply.http.body) ?: return ApiResult.Failed("malformed response")
                    val challenge = (json["serverId"] as? JsonPrimitive)?.contentOrNull?.takeIf { HEX_40.matches(it) }
                        ?: return ApiResult.Failed("malformed response")
                    ApiResult.Ok(challenge)
                }
                429 -> {
                    rateGate.observe(reply.http)
                    ApiResult.Failed(RATE_LIMITED, ApiFailure.RATE_LIMITED)
                }
                in 500..599 -> ApiResult.Failed("backend unavailable")
                else -> ApiResult.Failed("HTTP ${reply.http.status}")
            }
        }
    }

    private suspend fun joinMojangSession(session: ValidSession, serverId: String): ApiResult.Failed? {
        try {
            runInterruptible(Dispatchers.IO) {
                sessionJoiner.joinServer(session.profileId, session.accessToken, serverId)
            }
            return null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: AuthenticationException) {
            logger.warn("Mojang session join failed: {}", redact(error.message.orEmpty(), session.accessToken))
            return ApiResult.Failed(VERIFY_FAILED, ApiFailure.AUTH_FAILED)
        } catch (error: IOException) {
            logger.warn("Mojang session join I/O error: {}", redact(error.message.orEmpty(), session.accessToken))
            return ApiResult.Failed(VERIFY_FAILED, ApiFailure.AUTH_FAILED)
        } catch (error: Exception) {
            logger.warn("Mojang session join failed ({})", error.javaClass.simpleName)
            return ApiResult.Failed(VERIFY_FAILED, ApiFailure.AUTH_FAILED)
        }
    }

    private suspend fun verifySession(session: ValidSession, challenge: String, nonce: String): ApiResult<String> {
        if (rateGate.isBlocked()) return ApiResult.Failed(RATE_LIMITED, ApiFailure.RATE_LIMITED)
        val uri = parseUri("$baseUrl/api/auth/verify") ?: return ApiResult.Failed("invalid backend url")
        val payload = buildJsonObject {
            put("username", session.username)
            put("serverId", challenge)
            put("nonce", nonce)
        }.toString()
        val verifyStartedAt = clock()
        val headers = mapOf("Content-Type" to "application/json", "Accept" to "application/json")
        val reply = sendRequest("POST", uri, headers, payload) ?: return ApiResult.Failed("network error")
        return when (reply) {
            is SendOutcome.TooLarge -> ApiResult.Failed("response too large")
            is SendOutcome.Reply -> when (reply.http.status) {
                200 -> {
                    val json = parseJsonObject(reply.http.body) ?: return ApiResult.Failed("malformed response")
                    val token = (json["token"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: return ApiResult.Failed("malformed response")
                    val expiresInSeconds = (json["expiresInSeconds"] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
                        ?.takeIf { it > 0 }
                        ?: return ApiResult.Failed("malformed response")
                    val ttlMs = minOf(expiresInSeconds, MAX_TOKEN_TTL_SECONDS) * 1000L
                    val expiresAt = if (verifyStartedAt > Long.MAX_VALUE - ttlMs) Long.MAX_VALUE else verifyStartedAt + ttlMs
                    cached.set(CachedToken(session.profileId, token, expiresAt))
                    ApiResult.Ok(token)
                }
                401 -> ApiResult.Failed(VERIFY_FAILED, ApiFailure.AUTH_FAILED)
                429 -> {
                    rateGate.observe(reply.http)
                    ApiResult.Failed(RATE_LIMITED, ApiFailure.RATE_LIMITED)
                }
                in 500..599 -> ApiResult.Failed("backend unavailable")
                else -> ApiResult.Failed("HTTP ${reply.http.status}")
            }
        }
    }

    private sealed interface SendOutcome {
        data class Reply(val http: HttpReply) : SendOutcome
        data object TooLarge : SendOutcome
    }

    private suspend fun sendRequest(method: String, uri: URI, headers: Map<String, String>, body: String?): SendOutcome? = try {
        SendOutcome.Reply(runInterruptible(Dispatchers.IO) { transport.send(method, uri, headers, body) })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: BodyTooLargeException) {
        SendOutcome.TooLarge
    } catch (failure: IOException) {
        logger.warn("GSM auth request to {}{} failed: {}: {}", uri.host, uri.path, failure.javaClass.simpleName, failure.message.orEmpty())
        null
    }

    private fun parseUri(raw: String): URI? = try {
        URI.create(raw)
    } catch (_: IllegalArgumentException) {
        null
    }

    companion object {
        const val REFRESH_MARGIN_MS = 5 * 60_000L
        const val NOT_SIGNED_IN = "not signed in to minecraft"
        const val VERIFY_FAILED = "could not verify minecraft session"
        const val RATE_LIMITED = "rate limited"
        private const val MAX_TOKEN_TTL_SECONDS = 7L * 24 * 60 * 60
        private const val JOIN_SERVER_ID_PREFIX = "gsm-auth-v1:"
        private val HEX_40 = Regex("[0-9a-f]{40}")
        private val random = SecureRandom()

        private fun newNonce(): String = HexFormat.of().formatHex(ByteArray(20).also { random.nextBytes(it) })

        internal fun joinServerId(nonce: String, challenge: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$JOIN_SERVER_ID_PREFIX$nonce:$challenge".toByteArray(StandardCharsets.UTF_8))
            return HexFormat.of().formatHex(digest, 0, 20)
        }

        internal fun parseJsonObject(body: String): JsonObject? = try {
            Json.parseToJsonElement(body) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        }

        internal fun redact(text: String, secret: String): String =
            if (secret.isEmpty()) text else text.replace(secret, "<redacted>", ignoreCase = true)
    }
}
