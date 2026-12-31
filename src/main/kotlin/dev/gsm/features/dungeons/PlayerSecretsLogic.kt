package dev.gsm.features.dungeons

import dev.gsm.core.net.ApiFailure
import dev.gsm.core.net.ApiResult
import dev.gsm.core.net.GsmPvClient
import dev.gsm.core.net.GsmSecretsResponse
import dev.gsm.core.net.HypixelApi
import dev.gsm.core.net.then
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

internal data class SecretCount(val name: String, val total: Int?)

internal data class SecretResult(val name: String, val found: Int?)

internal sealed interface SecretPhase {
    data object Tracking : SecretPhase
    data object Counting : SecretPhase
    data class Done(val results: List<SecretResult>) : SecretPhase
    data class Failed(val reason: String) : SecretPhase
}

internal class SecretRun(val names: List<String>) {
    var phase: SecretPhase = SecretPhase.Tracking
        private set
    private var start: Map<String, SecretCount>? = null

    val keptOnWorldChange: Boolean get() = phase != SecretPhase.Tracking

    fun startCounted(counts: Map<String, SecretCount>): Boolean {
        start = counts
        return phase == SecretPhase.Counting
    }

    fun end(): Boolean {
        if (phase != SecretPhase.Tracking) return false
        phase = SecretPhase.Counting
        return start != null
    }

    fun endCounted(counts: Map<String, SecretCount>): List<SecretResult> {
        val before = checkNotNull(start) { "end counted before start" }
        return PlayerSecretsLogic.results(before, counts).also { phase = SecretPhase.Done(it) }
    }

    fun fail(reason: String) {
        phase = SecretPhase.Failed(reason)
    }
}

internal object PlayerSecretsLogic {
    const val MAX_PLAYERS = 5
    private const val RUN_START = "[NPC] Mort: You should find it useful if you get lost."
    private val teamScore = Regex("""Team Score: \d+ \([A-Z+]+\)(?:\s+\(NEW RECORD!\))?""")

    fun isRunStart(line: String): Boolean = line.trim() == RUN_START

    fun isRunEnd(line: String): Boolean = teamScore.matches(line.trim())

    fun roster(teammates: Collection<String>): List<String> =
        teammates.map(String::lowercase).distinct().sorted().take(MAX_PLAYERS)

    fun treasureHunter(root: JsonObject): Int? {
        val player = root["player"] as? JsonObject ?: return null
        val achievements = player["achievements"] as? JsonObject ?: return 0
        val count = achievements["skyblock_treasure_hunter"] ?: return 0
        return (count as? JsonPrimitive)?.intOrNull?.coerceAtLeast(0)
    }

    fun results(start: Map<String, SecretCount>, end: Map<String, SecretCount>): List<SecretResult> =
        start.keys.map { key ->
            val before = start.getValue(key)
            val after = end[key]
            val found = if (before.total != null && after?.total != null) (after.total - before.total).coerceAtLeast(0) else null
            SecretResult(after?.name ?: before.name, found)
        }

    suspend fun counts(
        api: HypixelApi,
        names: List<String>,
        maxAgeMs: Long,
        cached: Map<String, SecretCount> = emptyMap(),
    ): ApiResult<Map<String, SecretCount>> {
        val counts = linkedMapOf<String, SecretCount>()
        for (name in names) {
            val existing = cached[name]?.takeIf { it.total != null }
            if (existing != null) {
                counts[name] = existing
                continue
            }
            val count = api.mojangProfile(name).then { profile ->
                api.player(profile.uuid, maxAgeMs).then { ApiResult.Ok(SecretCount(profile.name, treasureHunter(it))) }
            }
            counts[name] = when (count) {
                is ApiResult.Ok -> count.value
                ApiResult.NoKey -> return ApiResult.NoKey
                is ApiResult.Failed -> if (count.kind == ApiFailure.REQUEST) SecretCount(name, null) else return count
            }
        }
        return ApiResult.Ok(counts)
    }

    suspend fun counts(
        pvClient: GsmPvClient,
        names: List<String>,
        cached: Map<String, SecretCount> = emptyMap(),
    ): ApiResult<Map<String, SecretCount>> = countsFromBackend(names, cached) { pvClient.secrets(it) }

    internal suspend fun countsFromBackend(
        names: List<String>,
        cached: Map<String, SecretCount> = emptyMap(),
        fetch: suspend (String) -> ApiResult<GsmSecretsResponse>,
    ): ApiResult<Map<String, SecretCount>> {
        val counts = linkedMapOf<String, SecretCount>()
        var failure: ApiResult.Failed? = null
        for (name in names) {
            val existing = cached[name]?.takeIf { it.total != null }
            if (existing != null) {
                counts[name] = existing
                continue
            }
            counts[name] = when (val result = fetch(name)) {
                is ApiResult.Ok -> SecretCount(result.value.player.name, result.value.secrets)
                ApiResult.NoKey -> return ApiResult.NoKey
                is ApiResult.Failed -> {
                    if (result.kind != ApiFailure.REQUEST) return result
                    failure = result
                    SecretCount(name, null)
                }
            }
        }
        return failure?.takeIf { counts.values.all { it.total == null } } ?: ApiResult.Ok(counts)
    }

    fun failureLine(reason: String): String = "secrets not counted, $reason"

    fun chatLine(results: List<SecretResult>): String =
        "secrets this run: " + results.joinToString(", ") { "${it.name} ${it.found ?: "?"}" }
}
