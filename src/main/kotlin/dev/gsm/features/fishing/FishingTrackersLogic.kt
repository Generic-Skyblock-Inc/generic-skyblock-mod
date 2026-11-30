package dev.gsm.features.fishing

import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.stripFormatting

internal enum class TreasureTier { GOOD, GREAT, OUTSTANDING }

internal enum class CatchScope { ANYWHERE, HOTSPOT, PLHLEGBLAST_POOL }

internal data class TrackedCreature(val name: String, val scope: CatchScope = CatchScope.ANYWHERE)

internal data class TrackedDrop(val item: String, val source: String)

internal enum class FishingArea(
    val label: String,
    val island: SkyBlockIsland,
    val creatures: List<TrackedCreature>,
    val drops: List<TrackedDrop> = emptyList(),
    val counted: Set<String>? = null,
) {
    BAYOU("bayou", SkyBlockIsland.BACKWATER_BAYOU, listOf(TrackedCreature("Titanoboa")),
        listOf(TrackedDrop("Titanoboa Shed", "Titanoboa"), TrackedDrop("Snake Eyes", "Titanoboa"))),
    JERRY("jerry workshop", SkyBlockIsland.JERRYS_WORKSHOP, listOf(TrackedCreature("Yeti"), TrackedCreature("Reindrake"))),
    CRIMSON(
        "crimson isle", SkyBlockIsland.CRIMSON_ISLE,
        listOf(
            TrackedCreature("Thunder"), TrackedCreature("Lord Jawbus"),
            TrackedCreature("Fiery Scuttler", CatchScope.HOTSPOT), TrackedCreature("Ragnarok", CatchScope.HOTSPOT),
            TrackedCreature("Plhlegblast", CatchScope.PLHLEGBLAST_POOL),
        ),
        listOf(TrackedDrop("Radioactive Vial", "Lord Jawbus")),
        setOf(
            "Magma Slug", "Moogma", "Lava Leech", "Pyroclastic Worm", "Lava Flame", "Fire Eel", "Taurus",
            "Volcanic Snail", "Magma Pillar", "Thunder", "Lord Jawbus", "Plhlegblast", "Fiery Scuttler", "Ragnarok",
        ),
    ),
    LOTUS("lotus atoll", SkyBlockIsland.LOTUS_ATOLL, listOf(TrackedCreature("Puddle Jumper"), TrackedCreature("Frog Prince")),
        listOf(TrackedDrop("Prince's Crown Jewel", "Frog Prince"))),
    MOONGLADE("moonglade marsh", SkyBlockIsland.GALATEA, listOf(TrackedCreature("The Loch Emperor"), TrackedCreature("Nessie"))),
    TORRHUS("torrhus canyon", SkyBlockIsland.TORRHUS_CANYON, listOf(TrackedCreature("Silkbreeze"), TrackedCreature("Giant Isopod")));

    companion object {
        fun of(island: SkyBlockIsland): FishingArea? = entries.firstOrNull { it.island == island }
    }
}

internal data class CatchContext(val inHotspot: Boolean, val area: String?)

internal sealed interface TrackerNote {
    data class Creature(val name: String, val took: Int, val previousAt: Long?) : TrackerNote
    data class Drop(val item: String, val source: String, val took: Int, val count: Int, val previousAt: Long?) : TrackerNote
}

internal object AreaTracking {
    const val PLHLEGBLAST_POOL = "Plhlegblast Pool"

    fun caught(area: FishingArea, counts: AreaCounts, creature: String, quantity: Int, context: CatchContext, at: Long): List<TrackerNote> {
        if (area.counted != null && creature !in area.counted) return emptyList()
        val notes = mutableListOf<TrackerNote>()
        for (tracked in area.creatures) {
            val counter = counts.creatures.getOrPut(tracked.name) { CatchCounter() }
            if (tracked.name == creature) {
                val previous = counter.lastAt
                notes += TrackerNote.Creature(creature, counter.caught(at), previous)
            } else if (counts(tracked.scope, context)) {
                counter.miss()
            }
        }
        for (drop in area.drops) {
            if (drop.source == creature) counts.drops.getOrPut(drop.item) { DropCounter() }.sourceCaught(quantity)
        }
        return notes
    }

    fun dropped(area: FishingArea, counts: AreaCounts, item: String, at: Long): TrackerNote? {
        val drop = area.drops.firstOrNull { it.item == item } ?: return null
        val counter = counts.drops.getOrPut(drop.item) { DropCounter() }
        val previous = counter.lastAt
        val took = counter.dropped(at)
        return TrackerNote.Drop(drop.item, drop.source, took, counter.count, previous)
    }

    private fun counts(scope: CatchScope, context: CatchContext): Boolean = when (scope) {
        CatchScope.ANYWHERE -> true
        CatchScope.HOTSPOT -> context.inHotspot
        CatchScope.PLHLEGBLAST_POOL -> context.area == PLHLEGBLAST_POOL
    }
}

internal object FishingTrackerParsers {
    private val treasure = Regex("""(?:[⛃\p{Co}]\s*)?(GOOD|GREAT|OUTSTANDING)(?: JUNK)? CATCH!.*""")
    private val rareDrop = Regex("""(?:VERY |CRAZY )?RARE DROP!\s+(.+?)(?:\s+x[\d,]+)?(?:\s+\(\+[\d,.]+%? .*?Magic Find\))?""")
    private val dye = Regex("""(?:SUPER )?WOW! (.+?) (?:found|lootshared)(?: an?)? (.+? Dye)(?: #[\d,]+)?!.*""")
    private val rank = Regex("""^\[[^]]+]\s*""")
    const val MAGMA_CORE = "Magma Core"
    const val TREASURE_DYE = "Treasure Dye"
    val magmaFieldsCreatures = setOf("Flaming Worm", "Lava Blaze", "Lava Pigman")

    fun treasureTier(raw: String): TreasureTier? =
        treasure.matchEntire(clean(raw))?.groupValues?.get(1)?.let(TreasureTier::valueOf)

    fun rareDropItem(raw: String): String? = rareDrop.matchEntire(clean(raw))?.groupValues?.get(1)?.trim()

    fun ownDye(raw: String, playerName: String): String? {
        val match = dye.matchEntire(clean(raw)) ?: return null
        val finder = match.groupValues[1].replace(rank, "").trim()
        return match.groupValues[2].takeIf { finder.equals(playerName, ignoreCase = true) }
    }

    private fun clean(raw: String) = stripFormatting(raw).trim().replace('’', '\'')
}

internal class ActiveClock(private val pauseAfterMs: Long) {
    private var lastActivity: Long? = null
    private var sampledAt: Long? = null
    var elapsed = 0L
        private set

    val running: Boolean get() = lastActivity != null

    fun activity(now: Long) {
        tick(now)
        lastActivity = now
    }

    fun tick(now: Long) {
        val last = lastActivity
        val previous = sampledAt
        if (last != null && previous != null) {
            val until = last + pauseAfterMs
            elapsed += (minOf(now, until) - previous).coerceAtLeast(0)
            if (now >= until) lastActivity = null
        }
        sampledAt = now
    }

    fun pause() {
        lastActivity = null
        sampledAt = null
    }

    fun reset() {
        pause()
        elapsed = 0
    }
}

internal fun perHour(amount: Number, elapsedMs: Long): Long? =
    if (elapsedMs < 1_000) null else (amount.toDouble() * 3_600_000 / elapsedMs).toLong()

internal fun formatAgo(millis: Long): String {
    val minutes = millis.coerceAtLeast(0) / 60_000
    val days = minutes / 1_440
    val hours = minutes % 1_440 / 60
    val rest = minutes % 60
    return when {
        days > 0 -> "${days}d ${hours}h"
        hours > 0 -> "${hours}h ${rest}m"
        else -> "${rest}m"
    }
}
