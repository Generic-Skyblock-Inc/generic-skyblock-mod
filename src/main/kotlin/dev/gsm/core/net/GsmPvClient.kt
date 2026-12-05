package dev.gsm.core.net

import dev.gsm.util.nowMs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal data class GsmPvResponse(val player: MojangProfile, val profiles: JsonArray)

internal data class GsmSecretsResponse(val player: MojangProfile, val secrets: Int)

internal class GsmPvClient(
    private val baseUrl: String,
    private val transport: GsmHttpTransport,
    sessionJoiner: SessionJoiner,
    private val clock: () -> Long = ::nowMs,
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(GsmPvClient::class.java)
    private val closed = AtomicBoolean()
    private val rateGate = GsmRateGate(clock)
    private val auth = GsmSessionAuth(baseUrl, transport, sessionJoiner, rateGate, clock)
    private val nextNetworkWarnAt = AtomicLong(Long.MIN_VALUE)

    suspend fun profile(name: String): ApiResult<GsmPvResponse> =
        request(name, "/api/pv/") { body -> parseProfileResponse(name, body) }

    suspend fun secrets(name: String): ApiResult<GsmSecretsResponse> =
        request(name, "/api/secrets/") { body -> parseSecretsResponse(name, body) }

    private suspend fun <T> request(
        name: String,
        pathPrefix: String,
        parse: (String) -> ApiResult<T>,
    ): ApiResult<T> {
        if (!nameShape.matches(name)) return ApiResult.Failed("invalid name")
        if (closed.get()) return ApiResult.Failed("closed")
        if (rateGate.isBlocked()) return ApiResult.Failed(GsmSessionAuth.RATE_LIMITED, ApiFailure.RATE_LIMITED)
        val encoded = URLEncoder.encode(name, StandardCharsets.UTF_8)
        val uri = parseUri("$baseUrl$pathPrefix$encoded") ?: return ApiResult.Failed("invalid backend url")

        val initialToken = when (val tokenResult = auth.token()) {
            is ApiResult.Ok -> tokenResult.value
            is ApiResult.Failed -> return tokenResult
            ApiResult.NoKey -> return ApiResult.NoKey
        }
        val firstOutcome = sendAuthorizedGet(uri, initialToken)
        if (firstOutcome is FetchOutcome.Reply && firstOutcome.http.status == 401) {
            val refreshedToken = when (val tokenResult = auth.token(invalidatedToken = initialToken)) {
                is ApiResult.Ok -> tokenResult.value
                is ApiResult.Failed -> return tokenResult
                ApiResult.NoKey -> return ApiResult.NoKey
            }
            val retryOutcome = sendAuthorizedGet(uri, refreshedToken)
            if (retryOutcome is FetchOutcome.Reply && retryOutcome.http.status == 401) {
                auth.invalidate(refreshedToken)
                return ApiResult.Failed(GsmSessionAuth.VERIFY_FAILED, ApiFailure.AUTH_FAILED)
            }
            return handleOutcome(name, retryOutcome, parse)
        }
        return handleOutcome(name, firstOutcome, parse)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        auth.clear()
        (transport as? AutoCloseable)?.close()
    }

    private sealed interface FetchOutcome {
        data class Reply(val http: HttpReply) : FetchOutcome
        data class Error(val failure: ApiResult.Failed) : FetchOutcome
    }

    private suspend fun sendAuthorizedGet(uri: URI, token: String): FetchOutcome {
        if (closed.get()) return FetchOutcome.Error(ApiResult.Failed("closed"))
        if (rateGate.isBlocked()) return FetchOutcome.Error(ApiResult.Failed(GsmSessionAuth.RATE_LIMITED, ApiFailure.RATE_LIMITED))
        val headers = mapOf("Authorization" to "Bearer $token", "Accept" to "application/json")
        return try {
            FetchOutcome.Reply(runInterruptible(Dispatchers.IO) { transport.send("GET", uri, headers, null) })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: BodyTooLargeException) {
            FetchOutcome.Error(ApiResult.Failed("response too large"))
        } catch (failure: IOException) {
            logNetworkFailure(uri, failure, token)
            FetchOutcome.Error(ApiResult.Failed("network error"))
        }
    }

    private fun <T> handleOutcome(name: String, outcome: FetchOutcome, parse: (String) -> ApiResult<T>): ApiResult<T> = when (outcome) {
        is FetchOutcome.Error -> outcome.failure
        is FetchOutcome.Reply -> when (outcome.http.status) {
            200 -> parse(outcome.http.body)
            404 -> ApiResult.Failed("unknown player $name")
            429 -> {
                rateGate.observe(outcome.http)
                ApiResult.Failed(GsmSessionAuth.RATE_LIMITED, ApiFailure.RATE_LIMITED)
            }
            in 500..599 -> ApiResult.Failed("backend unavailable")
            else -> ApiResult.Failed("HTTP ${outcome.http.status}")
        }
    }

    private fun parseProfileResponse(requestedName: String, body: String): ApiResult<GsmPvResponse> {
        val json = GsmSessionAuth.parseJsonObject(body) ?: return ApiResult.Failed("malformed response")
        val rawUuid = (json["uuid"] as? JsonPrimitive)?.contentOrNull?.takeIf(uuidShape::matches)
            ?: return ApiResult.Failed("malformed response")
        val uuid = SkyBlockProfiles.memberKey(rawUuid)
        val exactName = (json["name"] as? JsonPrimitive)?.contentOrNull?.takeIf(nameShape::matches) ?: requestedName
        val profiles = json["profiles"] as? JsonArray ?: return ApiResult.Failed("malformed response")
        return ApiResult.Ok(GsmPvResponse(MojangProfile(uuid, exactName), profiles))
    }

    private fun parseSecretsResponse(requestedName: String, body: String): ApiResult<GsmSecretsResponse> {
        val json = GsmSessionAuth.parseJsonObject(body) ?: return ApiResult.Failed("malformed response")
        val rawUuid = (json["uuid"] as? JsonPrimitive)?.contentOrNull?.takeIf(uuidShape::matches)
            ?: return ApiResult.Failed("malformed response")
        val uuid = SkyBlockProfiles.memberKey(rawUuid)
        val exactName = (json["name"] as? JsonPrimitive)?.contentOrNull?.takeIf(nameShape::matches) ?: requestedName
        val secrets = (json["secrets"] as? JsonPrimitive)
            ?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
            ?.coerceIn(0L, Int.MAX_VALUE.toLong())
            ?.toInt()
            ?: return ApiResult.Failed("malformed response")
        return ApiResult.Ok(GsmSecretsResponse(MojangProfile(uuid, exactName), secrets))
    }

    private fun logNetworkFailure(uri: URI, failure: IOException, secret: String) {
        val message = GsmSessionAuth.redact(failure.message.orEmpty(), secret)
        val now = clock()
        val next = nextNetworkWarnAt.get()
        if (now >= next && nextNetworkWarnAt.compareAndSet(next, now + NETWORK_WARN_INTERVAL_MS)) {
            logger.warn("GSM PV request to {}{} failed: {}: {}", uri.host, uri.path, failure.javaClass.simpleName, message)
        } else {
            logger.debug("GSM PV request to {}{} failed: {}: {}", uri.host, uri.path, failure.javaClass.simpleName, message)
        }
    }

    private fun parseUri(raw: String): URI? = try {
        URI.create(raw)
    } catch (_: IllegalArgumentException) {
        null
    }

    companion object {
        private const val NETWORK_WARN_INTERVAL_MS = 60_000L
        private val uuidShape = Regex("[0-9a-fA-F]{32}|[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
        private val nameShape = Regex("[A-Za-z0-9_]{1,16}")

        fun create(baseUrl: String = GsmBackendUrl.resolve()): GsmPvClient =
            GsmPvClient(baseUrl, JavaGsmHttpTransport(), MinecraftSessionJoiner)
    }
}
