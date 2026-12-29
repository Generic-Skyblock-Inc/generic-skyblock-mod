package dev.gsm.features.combat

import dev.gsm.util.JsonFiles
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.floor

@Serializable
internal data class RelicSpot(val x: Int, val y: Int, val z: Int) {
    fun distanceSq(x: Double, y: Double, z: Double): Double {
        val dx = this.x + 0.5 - x
        val dy = this.y + 0.5 - y
        val dz = this.z + 0.5 - z
        return dx * dx + dy * dy + dz * dz
    }
}

internal object SpidersDenLogic {
    data class DenGraph(val relics: List<RelicSpot>, val arachneAltar: RelicSpot?)

    sealed interface RelicChat {
        data object Found : RelicChat
        data object AlreadyFound : RelicChat
        data object AllFound : RelicChat
    }

    private const val RELIC_TAG = "SPIDER_RELIC"
    private const val ALTAR_NAME = "Arachne Summon"
    private const val RELIC_CLAIM_RANGE = 10.0
    private val relicReward = Regex("""^\+[\d,]+ Coins! \(\d+/\d+ Relics\)$""")
    private const val ALREADY_FOUND = "You've already found this relic!"
    private const val ALL_FOUND = "You've already found all the relics!"

    fun parseGraph(content: String): DenGraph {
        val nodes = JsonFiles.compactJson.parseToJsonElement(content) as? JsonObject ?: throw IllegalArgumentException("Spider's Den graph is not an object")
        val relics = mutableListOf<RelicSpot>()
        var altar: RelicSpot? = null
        for (node in nodes.values) {
            if (node !is JsonObject) continue
            val spot = node["Position"]?.jsonPrimitive?.contentOrNull?.let(::parsePosition) ?: continue
            val tags = node["Tags"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            if (RELIC_TAG in tags) relics += spot
            if (node["Name"]?.jsonPrimitive?.contentOrNull == ALTAR_NAME) altar = spot
        }
        return DenGraph(relics.distinct(), altar)
    }

    private fun parsePosition(text: String): RelicSpot? {
        val parts = text.split(':').map { it.trim().toDoubleOrNull() ?: return null }
        if (parts.size != 3 || parts.any { !it.isFinite() }) return null
        return RelicSpot(floor(parts[0]).toInt(), floor(parts[1]).toInt(), floor(parts[2]).toInt())
    }

    fun relicChat(raw: String): RelicChat? {
        val line = stripFormatting(raw).trim()
        return when {
            relicReward.matches(line) -> RelicChat.Found
            line == ALREADY_FOUND -> RelicChat.AlreadyFound
            line == ALL_FOUND -> RelicChat.AllFound
            else -> null
        }
    }

    fun nearestRelic(relics: Collection<RelicSpot>, x: Double, y: Double, z: Double): RelicSpot? =
        relics.filter { it.distanceSq(x, y, z) <= RELIC_CLAIM_RANGE * RELIC_CLAIM_RANGE }.minByOrNull { it.distanceSq(x, y, z) }

    fun isArachneNameplate(raw: String): Boolean {
        val name = stripFormatting(raw)
        return '❤' in name && "Arachne " in name && "Arachne's" !in name
    }
}

internal class ArachneAltar {
    var summoning = false
        private set
    var callings: Int? = null
        private set
    var spawned = false
        private set

    fun chat(raw: String) {
        val line = stripFormatting(raw).trim()
        when {
            line.startsWith(PLACED_PREFIX) && (CALLING in line || CRYSTAL in line) -> {
                summoning = true
                spawned = false
                callings = callingCount.find(line)?.groupValues?.get(1)?.toInt()
            }
            line.startsWith("${BOSS_PREFIX}No, this is impossible...") ||
                line.startsWith("${BOSS_PREFIX}I will be back, even stronger!") -> return
            line.startsWith(BOSS_PREFIX) -> {
                summoning = true
                spawned = true
            }
            line.startsWith(DOWN) -> clear()
        }
    }

    fun clear() {
        summoning = false
        callings = null
        spawned = false
    }

    private companion object {
        const val PLACED_PREFIX = "☄ "
        const val CALLING = "placed an Arachne's Calling!"
        const val CRYSTAL = "placed an Arachne Crystal!"
        const val BOSS_PREFIX = "[BOSS] Arachne: "
        const val DOWN = "ARACHNE DOWN!"
        val callingCount = Regex("""\((\d)/4\)$""")
    }
}
