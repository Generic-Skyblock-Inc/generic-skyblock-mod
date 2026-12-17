package dev.gsm.core.skyblock

import dev.gsm.util.cleanText

enum class SkyBlockIsland(val displayName: String, vararg aliases: String) {
    PRIVATE_ISLAND("Private Island", "Your Island"),
    HUB("Hub", "Village", "Bazaar Alley", "Bank", "Carnival", "Coal Mine", "Forest", "Foraging Camp", "Graveyard",
        "Mountain", "Ruins", "Wilderness", "Fisherman's Hut", "Farmhouse", "Mining District", "Unincorporated"),
    DARK_AUCTION("Dark Auction"),
    FARMING_ISLANDS("The Farming Islands", "Farming Islands", "The Barn", "Mushroom Desert", "Desert Settlement",
        "Desert Mountain", "Oasis", "Mushroom Gorge", "Glowing Mushroom Cave", "Overgrown Mushroom Cave"),
    THE_PARK("The Park", "Birch Park", "Spruce Woods", "Dark Thicket", "Savanna Woodland", "Jungle Island"),
    GOLD_MINE("Gold Mine"),
    DEEP_CAVERNS("Deep Caverns", "Gunpowder Mines", "Lapis Quarry", "Pigmen's Den", "Slimehill", "Diamond Reserve", "Obsidian Sanctuary"),
    DWARVEN_MINES("Dwarven Mines", "Dwarven Village", "The Mist", "Royal Palace", "The Forge", "Forge Basin", "Royal Mines",
        "Upper Mines", "Cliffside Veins", "Far Reserve", "Goblin Burrows", "Great Ice Wall", "Lava Springs", "Rampart's Quarry"),
    CRYSTAL_HOLLOWS("Crystal Hollows", "Mithril Deposits", "Goblin Holdout", "Jungle", "Precursor Remnants", "Magma Fields", "Crystal Nucleus",
        "Mines of Divan", "Jungle Temple", "Lost Precursor City", "Goblin Queen's Den", "Fairy Grotto", "Khazad-dûm"),
    GLACITE_TUNNELS("Glacite Tunnels", "Great Glacite Lake", "Dwarven Base Camp", "Fossil Research Center"),
    MINESHAFT("Mineshaft", "Glacite Mineshafts"),
    SPIDERS_DEN("Spider's Den", "Arachne's Sanctuary", "Arachne's Burrow", "Spider Mound", "Gravel Mines"),
    THE_END("The End", "Dragon's Nest", "Void Sepulture", "Void Slate", "Zealot Bruiser Hideout"),
    CRIMSON_ISLE("Crimson Isle", "Stronghold", "Barbarian Outpost", "Scarleton", "Scarleton Plaza", "Dragontail", "Burning Desert",
        "Blazing Volcano", "Cathedral", "Crimson Fields", "Dojo", "Magma Chamber", "Mystic Marsh", "Smoldering Tomb", "The Bastion", "The Wasteland"),
    GARDEN("Garden", "The Garden", "Garden Guest"),
    DUNGEON_HUB("Dungeon Hub"),
    CATACOMBS("Catacombs", "The Catacombs", "Dungeon", "Dungeons"),
    KUUDRA("Kuudra", "Kuudra's Hollow"),
    RIFT("The Rift", "Rift", "Rift Dimension", "Wyld Woods", "Black Lagoon", "Village Plaza", "West Village", "Living Cave",
        "Living Stillness", "Dreadfarm", "Mirrorverse", "Mountaintop", "Photon Pathway", "Rift Gallery", "Stillgore Château", "Walk of Fame",
        "Oubliette", "Infested House"),
    BACKWATER_BAYOU("Backwater Bayou"),
    LOTUS_ATOLL("Lotus Atoll", "Lotus Highlands", "Lotus Eater's Cave", "Tewtil Tunnel"),
    GALATEA("Galatea", "Moonglade Marsh", "Moonglade's Edge", "Tangleburg", "Tangleburg's Path", "Ancient Ruins", "Dive-Ember Pass",
        "Driptoad Delve", "Driptoad Pass", "Drowned Reliquary", "Evergreen Plateau", "Forest Temple", "Kelpwoven Tunnels", "Murkwater Depths",
        "Murkwater Loch", "Murkwater Shallows", "North Reaches", "North Wetlands", "Reefguard Pass", "Side-Ember Way",
        "South Wetlands", "Southern Reaches", "Squid Cave", "Stride-Ember Fissure", "Tomb Floodway", "Tranquil Pass",
        "Verdant Summit", "West Reaches", "Westbound Wetlands", "Wyrmgrove Tomb"),
    TORRHUS_CANYON("Torrhus Canyon", "Torrhus Springs", "Torrhus Heights", "Desert Temple", "Ant's Cave", "Hotspot Haven",
        "Spring Depths", "Spring Path", "Spring Shallows", "Critter Safari Entrance"),
    JERRYS_WORKSHOP("Jerry's Workshop", "Jerry Pond", "Sunken Jerry Pond", "Mount Jerry", "Glacial Cave", "Hot Springs", "Reflective Pond"),
    CRITTER_SAFARI("Critter Safari", "Safari", "Cavern Biome", "Forest Biome", "Haunted Biome", "Icy Biome"),
    UNKNOWN("Unknown");

    internal val names = listOf(displayName, *aliases)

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
