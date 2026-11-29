package dev.gsm.features.mining

import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.render.WaypointParser.Position

internal object CommissionWaypointsLogic {
    enum class Region { DWARVEN, GLACITE }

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

    fun isDone(progress: String): Boolean = progress.trim().equals("DONE", ignoreCase = true)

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

    private const val MITHRIL = 0xFF45BDE0.toInt()
    private const val TITANIUM = 0xFFD8D6D8.toInt()
    private const val DONE = 0xFF55FF55.toInt()
    private const val BASE_CAMP = 0xFFC86464.toInt()
    private const val EMISSARY = 0xFFFFFFFF.toInt()
}
