package dev.gsm.features.general

import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlin.math.abs

internal object IslandHelpersLogic {
    private val hikerRequest = Regex("""^\[NPC] Hungry Hiker: (?:The food I want is|I asked for food that is) (.+?)\.?$""")
    private val hikerFoods = mapOf(
        "from a cow" to "cooked beef",
        "meat from a fowl" to "cooked chicken",
        "red on the inside, green on the outside" to "melon slice",
        "a cooked potato" to "baked potato",
        "a stew" to "rabbit stew",
        "a grilled meat" to "cooked porkchop",
        "red and crunchy" to "apple",
        "made of wheat" to "bread",
    )
    private val treasureClue = Regex("""^\[NPC] Treasure Hunter: (.+)$""")
    private const val TREASURE_FOUND = "You found a treasure chest!"
    private const val DROP_TITLE = "DROP!"
    private val dicerIds = listOf("MELON_DICER", "PUMPKIN_DICER")

    sealed interface HikerRequest {
        val description: String

        data class Known(override val description: String, val food: String) : HikerRequest
        data class Unknown(override val description: String) : HikerRequest
    }

    fun hikerRequest(raw: String): HikerRequest? {
        val description = hikerRequest.matchEntire(clean(raw))?.groupValues?.get(1) ?: return null
        val food = hikerFoods[description.lowercase()] ?: return HikerRequest.Unknown(description)
        return HikerRequest.Known(description, food)
    }

    fun treasureClue(raw: String): String? = treasureClue.matchEntire(clean(raw))?.groupValues?.get(1)

    fun isTreasureFound(raw: String): Boolean = clean(raw) == TREASURE_FOUND

    fun isDicerDropTitle(title: String, heldItemId: String?): Boolean =
        DROP_TITLE in stripFormatting(title) && heldItemId != null && dicerIds.any(heldItemId::startsWith)

    private fun clean(raw: String) = stripFormatting(raw).trim()
}

@Serializable
internal data class TreasureSpot(val x: Int, val y: Int, val z: Int)

internal class TreasureHunt(learned: Map<String, TreasureSpot>) {
    private val spots = learned.toMutableMap()
    private var lastDug: Pair<TreasureSpot, Long>? = null

    val learned: Map<String, TreasureSpot> get() = spots

    var clue: String? = null
        private set

    val target: TreasureSpot? get() = clue?.let(spots::get)

    fun clue(text: String) {
        clue = text
    }

    fun dug(spot: TreasureSpot, now: Long) {
        lastDug = spot to now
    }

    fun found(now: Long): TreasureSpot? {
        val text = clue
        clue = null
        val (spot, at) = lastDug ?: return null
        lastDug = null
        if (text == null || now - at > DIG_WINDOW_MS || spots[text] == spot) return null
        spots[text] = spot
        return spot
    }

    fun forgetClue() {
        clue = null
        lastDug = null
    }

    private companion object {
        const val DIG_WINDOW_MS = 10_000L
    }
}

internal class TheodoliteRange {
    var range: IntRange? = null
        private set

    fun reset() {
        range = null
    }

    fun reading(playerY: Int, offset: Int): IntRange {
        val target = playerY + offset
        val slack = if (abs(offset) == SMALLEST_READING) EDGE_SLACK else 0
        val below = offset < 0
        val next = (target - UNCERTAINTY - if (below) 0 else slack)..(target + UNCERTAINTY + if (below) slack else 0)
        val previous = range
        val narrowed = if (previous != null && next.first <= previous.last && previous.first <= next.last) {
            maxOf(next.first, previous.first)..minOf(next.last, previous.last)
        } else next
        range = narrowed
        return narrowed
    }

    fun exact(playerY: Int): IntRange = (playerY..playerY).also { range = it }

    companion object {
        private const val UNCERTAINTY = 2
        private const val EDGE_SLACK = 2
        private const val SMALLEST_READING = 5

        fun format(range: IntRange): String =
            if (range.first == range.last) "target y ${range.first}" else "target y ${range.first}-${range.last}"
    }
}
