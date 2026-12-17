package dev.gsm.features.fishing

import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ShortTimeUnit
import dev.gsm.util.formatShortDuration

internal enum class TreasureTier { GOOD, GREAT, OUTSTANDING, MUSICAL }

internal enum class CatchScope { ANYWHERE, HOTSPOT, PLHLEGBLAST_POOL }

internal data class TrackedCreature(val name: String, val scope: CatchScope = CatchScope.ANYWHERE)

internal data class TrackedDrop(val item: String, val source: String)

internal enum class FishingArea(
    val label: String,
    val island: SkyBlockIsland,
    val creatures: List<TrackedCreature>,
    val drops: List<TrackedDrop> = emptyList(),
    val counted: Set<String>? = null,
    val extraIslands: Set<SkyBlockIsland> = emptySet(),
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
    TORRHUS("torrhus canyon", SkyBlockIsland.TORRHUS_CANYON, listOf(TrackedCreature("Silkbreeze"), TrackedCreature("Giant Isopod"))),
    WATER_HOTSPOTS(
        "water hotspots", SkyBlockIsland.SPIDERS_DEN,
        listOf(
            TrackedCreature("Alligator", CatchScope.HOTSPOT),
            TrackedCreature("Blue Ringed Octopus", CatchScope.HOTSPOT),
            TrackedCreature("Wiki Tiki", CatchScope.HOTSPOT),
        ),
        listOf(TrackedDrop("Tiki Mask", "Wiki Tiki")),
        extraIslands = setOf(
            SkyBlockIsland.HUB, SkyBlockIsland.BACKWATER_BAYOU, SkyBlockIsland.JERRYS_WORKSHOP, SkyBlockIsland.LOTUS_ATOLL,
            SkyBlockIsland.THE_PARK, SkyBlockIsland.TORRHUS_CANYON,
        ),
    );

    companion object {
        fun of(island: SkyBlockIsland): FishingArea? = on(island).firstOrNull()

        fun on(island: SkyBlockIsland): List<FishingArea> = entries.filter { it.island == island || island in it.extraIslands }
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
    private val treasure = Regex("""(?:[⛃♪\p{Co}]\s*)?(GOOD|GREAT|OUTSTANDING|MUSICAL)(?: JUNK)? CATCH!\s*(.*)""")
    private val rareDrop = Regex("""(?:VERY |CRAZY )?RARE DROP!\s+(.+?)(?:\s+x[\d,]+)?(?:\s+\(\+[\d,.]+%?\s*[✯\uE01A]?\s*Magic Find\))?""")
    private val dye = Regex("""(?:SUPER )?WOW! (.+?) (?:found|lootshared)(?: an?)? (.+? Dye)(?: #[\d,]+)?!.*""")
    private val rank = Regex("""^\[[^]]+]\s*""")
    const val MAGMA_CORE = "Magma Core"
    const val TREASURE_DYE = "Treasure Dye"
    val magmaFieldsCreatures = setOf("Flaming Worm", "Lava Blaze", "Lava Pigman")

    fun treasureTier(raw: String): TreasureTier? =
        treasure.matchEntire(cleanFishingText(raw))?.groupValues?.get(1)?.let(TreasureTier::valueOf)

    fun treasureBody(raw: String): String? = treasure.matchEntire(cleanFishingText(raw))?.groupValues?.get(2)

    fun rareDropItem(raw: String): String? = rareDrop.matchEntire(cleanFishingText(raw))?.groupValues?.get(1)?.trim()

    fun ownDye(raw: String, playerName: String): String? {
        val match = dye.matchEntire(cleanFishingText(raw)) ?: return null
        val finder = match.groupValues[1].replace(rank, "").trim()
        return match.groupValues[2].takeIf { finder.equals(playerName, ignoreCase = true) }
    }
}
internal fun formatAgo(millis: Long): String = formatShortDuration(
    millis.coerceAtLeast(0) / 1000, smallest = if (millis < 3_600_000) ShortTimeUnit.SECONDS else ShortTimeUnit.MINUTES,
)
