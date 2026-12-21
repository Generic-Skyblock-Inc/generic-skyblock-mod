package dev.gsm.features.dungeons.run

import dev.gsm.core.net.ApiResult
import dev.gsm.core.net.GsmPvClient
import dev.gsm.core.net.GsmPvResponse
import dev.gsm.core.net.HypixelApi
import dev.gsm.core.net.HypixelKey
import dev.gsm.core.net.SkyBlockProfiles
import dev.gsm.core.net.then
import dev.gsm.core.repo.NeuRepo
import dev.gsm.features.dungeons.DungeonFloor
import dev.gsm.features.dungeons.PartyFinderParser
import dev.gsm.features.general.profileviewer.ProfileLeveling
import dev.gsm.features.general.profileviewer.ProfileLoader
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.obj
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.util.Locale

internal data class FloorPb(val master: Boolean, val floor: Int, val millis: Long) {
    val label: String get() = when {
        master -> "M$floor"
        floor == 0 -> "E"
        else -> "F$floor"
    }
}

internal data class JoinerProfile(val catacombsLevel: Double?, val secrets: Long?, val bestPb: FloorPb?)

internal data class JoinerRequirements(val catacombsLevel: Double, val secrets: Long)

internal object PartyJoinStats {
    fun catacombsLevel(xp: Double, catacombsXp: List<Long>): Double? =
        if (catacombsXp.isEmpty()) null else ProfileLeveling.fromIncrements(xp, catacombsXp).fractional

    fun profile(root: JsonObject, uuid: String, catacombsXp: List<Long>, floor: DungeonFloor? = null): JoinerProfile? {
        val chosen = SkyBlockProfiles.selected(root) ?: SkyBlockProfiles.all(root).firstOrNull() ?: return null
        val member = chosen.obj("members")?.obj(SkyBlockProfiles.memberKey(uuid)) ?: return null
        val dungeons = member.obj("dungeons")
        val types = dungeons?.obj("dungeon_types")
        val xp = (types?.obj("catacombs")?.get("experience") as? JsonPrimitive)?.doubleOrNull
        val secrets = (dungeons?.get("secrets") as? JsonPrimitive)?.doubleOrNull?.toLong()?.coerceAtLeast(0)
        return JoinerProfile(xp?.let { catacombsLevel(it, catacombsXp) }, secrets, bestPb(types, floor))
    }

    fun chatLine(join: PartyFinderParser.Join, profile: JoinerProfile): String = listOfNotNull(
        join.player,
        profile.catacombsLevel?.let { "cata ${String.format(Locale.ROOT, "%.1f", it)}" },
        "${join.className.lowercase()} ${join.level}",
        profile.secrets?.let { "${formatCoins(it.toDouble()).lowercase()} secrets" },
        profile.bestPb?.let { "${it.label} S+ ${formatDuration(it.millis)}" },
    ).joinToString(", ")

    fun shortfalls(profile: JoinerProfile, requirements: JoinerRequirements): List<String> = buildList {
        val level = profile.catacombsLevel
        if (requirements.catacombsLevel > 0 && level != null && level < requirements.catacombsLevel) {
            add("cata ${oneDecimal(level)} < ${oneDecimal(requirements.catacombsLevel)}")
        }
        val secrets = profile.secrets
        if (requirements.secrets > 0 && secrets != null && secrets < requirements.secrets) {
            add("${formatCoins(secrets.toDouble()).lowercase()} secrets < ${formatCoins(requirements.secrets.toDouble()).lowercase()}")
        }
    }

    suspend fun fetch(
        api: HypixelApi,
        name: String,
        pvClient: GsmPvClient? = null,
        floor: DungeonFloor? = null,
    ): ApiResult<JoinerProfile?> =
        load(
            name = name,
            catacombsXp = NeuRepo.index?.leveling?.catacombsXp.orEmpty(),
            fetchGsm = pvClient?.let { client -> { target -> client.profile(target) } },
            hasPersonalKey = { api.keyState() is HypixelKey.State.Present },
            fetchPersonal = { target ->
                api.mojangProfile(target).then { player ->
                    api.profiles(player.uuid).then {
                        ApiResult.Ok(profile(it, player.uuid, NeuRepo.index?.leveling?.catacombsXp.orEmpty(), floor))
                    }
                }
            },
            floor = floor,
        )

    internal suspend fun load(
        name: String,
        catacombsXp: List<Long>,
        fetchGsm: (suspend (String) -> ApiResult<GsmPvResponse>)?,
        hasPersonalKey: () -> Boolean,
        fetchPersonal: suspend (String) -> ApiResult<JoinerProfile?>,
        floor: DungeonFloor? = null,
    ): ApiResult<JoinerProfile?> {
        if (fetchGsm == null) return if (hasPersonalKey()) fetchPersonal(name) else ApiResult.NoKey
        return when (val primary = fetchGsm(name)) {
            is ApiResult.Ok -> {
                val root = JsonObject(mapOf("profiles" to primary.value.profiles))
                ApiResult.Ok(profile(root, primary.value.player.uuid, catacombsXp, floor))
            }
            ApiResult.NoKey -> if (hasPersonalKey()) fetchPersonal(name) else ApiResult.NoKey
            is ApiResult.Failed -> if (ProfileLoader.shouldFallback(primary) && hasPersonalKey()) fetchPersonal(name) else primary
        }
    }

    private fun bestPb(types: JsonObject?, preferredFloor: DungeonFloor? = null): FloorPb? {
        if (preferredFloor != null) {
            val (key, master, number) = floorKey(preferredFloor)
            val millis = (types?.obj(key)?.obj("fastest_time_s_plus")?.get(number.toString()) as? JsonPrimitive)
                ?.doubleOrNull?.toLong()?.takeIf { it > 0 }
            if (millis != null) return FloorPb(master, number, millis)
        }
        for ((key, master) in listOf("master_catacombs" to true, "catacombs" to false)) {
            val times = types?.obj(key)?.obj("fastest_time_s_plus") ?: continue
            val best = times.entries.mapNotNull { (floor, value) ->
                val number = floor.toIntOrNull() ?: return@mapNotNull null
                val millis = (value as? JsonPrimitive)?.doubleOrNull?.toLong()?.takeIf { it > 0 } ?: return@mapNotNull null
                FloorPb(master, number, millis)
            }.maxByOrNull { it.floor }
            if (best != null) return best
        }
        return null
    }

    private fun floorKey(floor: DungeonFloor): Triple<String, Boolean, Int> = when {
        floor == DungeonFloor.E -> Triple("catacombs", false, 0)
        floor.name.startsWith("M") -> Triple("master_catacombs", true, floor.name.drop(1).toInt())
        else -> Triple("catacombs", false, floor.name.drop(1).toInt())
    }

    private fun oneDecimal(value: Double): String = String.format(Locale.ROOT, "%.1f", value).removeSuffix(".0")
}
