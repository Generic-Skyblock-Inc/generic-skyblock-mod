package dev.gsm.features.mining

import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.util.stripFormatting
import kotlin.math.abs

internal object CommissionWaypointsLogic {
    enum class Region { DWARVEN, GLACITE }

    enum class MenuStatus { COMPLETED, IN_PROGRESS, NOT_STARTED }

    data class Spot(val label: String, val position: Position, val color: Int, val done: Boolean)

    private enum class Site(val label: String, val region: Region, val color: Int, val positions: List<Position>) {
        LAVA_SPRINGS("Lava Springs", Region.DWARVEN, MITHRIL, listOf(Position(60, 197, -15))),
        CLIFFSIDE_VEINS("Cliffside Veins", Region.DWARVEN, MITHRIL, listOf(Position(40, 128, 40))),
        RAMPARTS_QUARRY("Rampart's Quarry", Region.DWARVEN, MITHRIL, listOf(Position(-100, 150, -20))),
        UPPER_MINES("Upper Mines", Region.DWARVEN, MITHRIL, listOf(Position(-130, 174, -50))),
        ROYAL_MINES("Royal Mines", Region.DWARVEN, MITHRIL, listOf(Position(130, 154, 30))),
        GLACITE_WALKER("Glacite Walker", Region.DWARVEN, MITHRIL, listOf(Position(0, 128, 150))),
        AQUAMARINE("Aquamarine", Region.GLACITE, 0xFF334CB1.toInt(), listOf(
            Position(20, 136, 370), Position(-14, 132, 386), Position(6, 137, 411), Position(50, 117, 302),
        )),
        ONYX("Onyx", Region.GLACITE, 0xFF5A5A5A.toInt(), listOf(
            Position(4, 127, 307), Position(-3, 139, 434), Position(77, 118, 411), Position(-68, 130, 404),
        )),
        PERIDOT("Peridot", Region.GLACITE, 0xFF667F33.toInt(), listOf(
            Position(66, 144, 284), Position(94, 154, 284), Position(-62, 147, 303), Position(-77, 119, 283),
            Position(87, 122, 394), Position(-73, 122, 456),
        )),
        CITRINE("Citrine", Region.GLACITE, 0xFF9C7A4F.toInt(), listOf(
            Position(-86, 143, 261), Position(74, 150, 327), Position(63, 137, 343), Position(38, 119, 386),
            Position(55, 150, 400), Position(-45, 127, 415), Position(-60, 144, 424), Position(-54, 132, 410),
        )),
    }

    private val emissaries = listOf(
        Position(58, 198, -8), Position(42, 134, 22), Position(-72, 153, -10), Position(-132, 174, -50),
        Position(171, 150, 31), Position(-37, 200, -131), Position(89, 198, -92),
    )
    private val baseCamp = Position(-7, 126, 229)
    private val glaciteAreas = setOf("dwarven base camp", "great glacite lake", "glacite tunnels", "glacite lake")

    fun region(island: SkyBlockIsland, area: String?): Region? = when (island) {
        SkyBlockIsland.GLACITE_TUNNELS -> Region.GLACITE
        SkyBlockIsland.DWARVEN_MINES -> if (area?.trim()?.lowercase() in glaciteAreas) Region.GLACITE else Region.DWARVEN
        else -> null
    }

    private val menuProgressPattern = Regex("""^Progress:\s*(\d+(?:\.\d+)?)%$""", RegexOption.IGNORE_CASE)

    fun isDone(progress: String): Boolean = progress.trim().equals("DONE", ignoreCase = true)

    fun menuStatus(lore: List<String>): MenuStatus? {
        for (raw in lore) {
            val line = stripFormatting(raw).trim()
            if (line == "COMPLETED") return MenuStatus.COMPLETED
            val match = menuProgressPattern.matchEntire(line) ?: continue
            val percent = match.groupValues[1].toDoubleOrNull() ?: continue
            return when {
                percent >= 100.0 -> MenuStatus.COMPLETED
                percent > 0.0 -> MenuStatus.IN_PROGRESS
                else -> MenuStatus.NOT_STARTED
            }
        }
        return null
    }

    fun isCompletedInMenu(lore: List<String>): Boolean = menuStatus(lore) == MenuStatus.COMPLETED

    data class MobInfo(val type: String, val name: String, val maxHealth: Float)

    private fun MobInfo.hasBaseHealth(base: Float): Boolean = mayorHealthMultipliers.any { mayor ->
        mobHealthMultipliers.any { mob -> abs(maxHealth - base.toDouble() * mayor * mob) < HEALTH_TOLERANCE }
    }

    private class MobRule(val commission: String, val matches: (MobInfo) -> Boolean)

    private val mobRules = listOf(
        MobRule("Goblin Slayer") { it.name == "Goblin" || it.name == "Weakling" },
        MobRule("Golden Goblin Slayer") { it.name.contains("Golden Goblin") },
        MobRule("Star Sentry Puncher") { it.name == "Crystal Sentry" },
        MobRule("Glacite Walker Slayer") { it.name == "Ice Walker" },
        MobRule("Treasure Hoarder Puncher") { it.name in treasureHoarderNames },
        MobRule("Automaton Slayer") { it.type == "iron_golem" && automatonHealth.any { base -> it.hasBaseHealth(base) } },
        MobRule("Team Treasurite Member Slayer") { it.name == "Team Treasurite" },
        MobRule("Corleone Slayer") { it.name == "Team Treasurite" && it.hasBaseHealth(CORLEONE_HEALTH) },
        MobRule("Yog Slayer") { it.type == "magma_cube" && it.hasBaseHealth(YOG_HEALTH) },
        MobRule("Thyst Slayer") { it.type == "endermite" && it.hasBaseHealth(THYST_HEALTH) },
        MobRule("Sludge Slayer") { it.type == "slime" && sludgeHealth.any { base -> it.hasBaseHealth(base) } },
    )

    fun activeMobCommissions(commissions: Map<String, String>): Set<String> = mobRules.map { it.commission }
        .filter { rule -> commissions.any { (name, progress) -> name.trim().startsWith(rule, ignoreCase = true) && !isDone(progress) } }
        .toSet()

    fun isCommissionMob(mob: MobInfo, active: Set<String>): Boolean =
        mobRules.any { it.commission in active && it.matches(mob.copy(name = stripFormatting(mob.name).trim())) }

    fun spots(commissions: Map<String, String>, region: Region, showBaseCamp: Boolean, showEmissaries: Boolean): List<Spot> =
        buildList {
            for ((name, progress) in commissions) {
                val done = isDone(progress)
                for (site in Site.entries) {
                    if (site.region != region || !name.contains(site.label, ignoreCase = true)) continue
                    val color = when {
                        done -> DONE
                        site.color == MITHRIL && name.contains("Titanium", ignoreCase = true) -> TITANIUM
                        else -> site.color
                    }
                    val label = if (done) "${site.label} (done)" else site.label
                    for (position in site.positions) add(Spot(label, position, color, done))
                }
            }
            when (region) {
                Region.GLACITE -> if (showBaseCamp) add(Spot("Base Camp", baseCamp, BASE_CAMP, false))
                Region.DWARVEN -> if (showEmissaries && commissions.values.any(::isDone)) {
                    for (position in emissaries) add(Spot("Emissary", position, EMISSARY, false))
                }
            }
        }

    private val treasureHoarderNames = setOf("Treasure Hoarder", "Treasure Hunter", "Treasuer Hunter")
    private val automatonHealth = setOf(15_000f, 20_000f)
    private val sludgeHealth = setOf(5_000f, 10_000f, 25_000f)
    private val mayorHealthMultipliers = listOf(1.0, 1.1, 2.0)
    private val mobHealthMultipliers = listOf(1.0, 3.0, 4.0, 12.0)
    private const val HEALTH_TOLERANCE = 1.0
    private const val CORLEONE_HEALTH = 1_000_000f
    private const val YOG_HEALTH = 35_000f
    private const val THYST_HEALTH = 5_000f
    private const val MITHRIL = 0xFF45BDE0.toInt()
    private const val TITANIUM = 0xFFD8D6D8.toInt()
    private const val DONE = 0xFF55FF55.toInt()
    private const val BASE_CAMP = 0xFFC86464.toInt()
    private const val EMISSARY = 0xFFFFFFFF.toInt()
}
