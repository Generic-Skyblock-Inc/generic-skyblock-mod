package dev.gsm.core.skyblock

import dev.gsm.util.cleanText

enum class SkyBlockIsland(val displayName: String, vararg aliases: String) {
    PRIVATE_ISLAND("Private Island", "Your Island"),
    HUB("Hub", "Village", "Hub Village"),
    DARK_AUCTION("Dark Auction"),
    FARMING_ISLANDS("The Farming Islands", "Farming Islands", "The Barn", "Mushroom Desert"),
    THE_PARK("The Park", "Birch Park", "Spruce Woods", "Dark Thicket", "Savanna Woodland", "Jungle Island"),
    GOLD_MINE("Gold Mine"),
    DEEP_CAVERNS("Deep Caverns", "Gunpowder Mines", "Lapis Quarry", "Pigmen's Den", "Slimehill", "Diamond Reserve", "Obsidian Sanctuary"),
    DWARVEN_MINES("Dwarven Mines", "Dwarven Village", "The Mist", "Royal Palace", "The Forge"),
    CRYSTAL_HOLLOWS("Crystal Hollows", "Mithril Deposits", "Goblin Holdout", "Jungle", "Precursor Remnants", "Magma Fields", "Crystal Nucleus"),
    GLACITE_TUNNELS("Glacite Tunnels", "Glacite Lake", "Fossil Research Center"),
    MINESHAFT("Mineshaft", "Glacite Mineshaft"),
    SPIDERS_DEN("Spider's Den", "Arachne's Sanctuary", "Spider Mound"),
    THE_END("The End", "Dragon's Nest", "Void Sepulture", "Zealot Bruiser Hideout"),
    CRIMSON_ISLE("Crimson Isle", "Stronghold", "Barbarian Outpost", "Scarleton", "Dragontail"),
    GARDEN("Garden", "The Garden", "Garden Guest"),
    DUNGEON_HUB("Dungeon Hub"),
    CATACOMBS("Catacombs", "The Catacombs", "Dungeon"),
    KUUDRA("Kuudra", "Kuudra's Hollow"),
    RIFT("The Rift", "Rift", "Rift Dimension"),
    BACKWATER_BAYOU("Backwater Bayou"),
    LOTUS_ATOLL("Lotus Atoll"),
    GALATEA("Galatea", "Moonglade Marsh", "Galatea's Mangrove", "Galatea's Lushlilac"),
    TORRHUS_CANYON("Torrhus Canyon", "Torrhus Springs", "Desert Temple"),
    JERRYS_WORKSHOP("Jerry's Workshop", "Jerry Pond", "Jerry's Pond"),
    CRITTER_SAFARI("Critter Safari", "Safari"),
    UNKNOWN("Unknown");

    private val names = listOf(displayName, *aliases)

    companion object {
        private val byName = entries.flatMap { island -> island.names.map { it.lowercase() to island } }.toMap()
        private val tabArea = Regex("""^\s*(?:Area|Dungeon):\s*(.+)""", RegexOption.IGNORE_CASE)
        private val sidebarArea = Regex("""^\s*[⏣ф\uE067\uE020]\s*(.+)""")
        private val gardenPestSuffix = Regex("""^The Garden\s+[\uE018\uE07F]\s+x\d+$""", RegexOption.IGNORE_CASE)
        private val kuudraTierSuffix = Regex("""kuudra's hollow\s+\(t[1-5]\)""")
        private val floorPattern = Regex("""\b(?:the\s+)?catacombs\s*\(\s*(Entrance|[FM][1-7]|E)\s*\)""", RegexOption.IGNORE_CASE)

        fun detect(scoreboardLines: List<String>, tabLines: List<String>): SkyBlockIsland =
            location(scoreboardLines, tabLines).island

        internal data class Location(val island: SkyBlockIsland, val area: String?, val floor: String?)

        internal fun location(scoreboardLines: List<String>, tabLines: List<String>): Location {
            val area = scoreboardArea(scoreboardLines)
            val tabArea = tabLocation(tabLines)
            val floor = dungeonFloor(scoreboardLines, tabLines)
            val areaIsland = fromName(area)
            val tabIsland = fromName(tabArea)
            val island = when {
                floor != null -> CATACOMBS
                areaIsland == GLACITE_TUNNELS || areaIsland == MINESHAFT || areaIsland == KUUDRA -> areaIsland
                tabIsland != UNKNOWN -> tabIsland
                else -> areaIsland.takeUnless { it == UNKNOWN } ?: scoreboardLines.firstNotNullOfOrNull { line ->
                    fromName(line).takeUnless { it == UNKNOWN }
                } ?: UNKNOWN
            }
            return Location(island, area ?: tabArea, floor)
        }

        private fun tabLocation(lines: List<String>): String? =
            lines.firstNotNullOfOrNull { tabArea.find(cleanText(it))?.groupValues?.get(1)?.trim() }

        private fun scoreboardArea(lines: List<String>): String? =
            lines.firstNotNullOfOrNull { sidebarArea.find(cleanText(it))?.groupValues?.get(1)?.trim() }

        private fun dungeonFloor(scoreboard: List<String>, tab: List<String>): String? {
            val match = scoreboard.firstNotNullOfOrNull { floorPattern.find(cleanText(it)) }
                ?: tab.firstNotNullOfOrNull { floorPattern.find(cleanText(it)) }
            return match?.groupValues?.get(1)?.uppercase()?.let { if (it == "ENTRANCE") "E" else it }
        }

        private fun fromName(name: String?): SkyBlockIsland {
            val key = name?.let(::cleanText)?.replace('’', '\'')?.lowercase() ?: return UNKNOWN
            return when {
                gardenPestSuffix.matches(key) -> GARDEN
                kuudraTierSuffix.matches(key) -> KUUDRA
                else -> byName[key] ?: UNKNOWN
            }
        }
    }
}
