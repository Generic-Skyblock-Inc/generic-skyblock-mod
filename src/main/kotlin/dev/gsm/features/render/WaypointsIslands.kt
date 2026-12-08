package dev.gsm.features.render

import dev.gsm.core.skyblock.SkyBlockIsland

internal object IslandModes {
    private val modes = mapOf(
        SkyBlockIsland.PRIVATE_ISLAND to "dynamic",
        SkyBlockIsland.HUB to "hub",
        SkyBlockIsland.DARK_AUCTION to "dark_auction",
        SkyBlockIsland.FARMING_ISLANDS to "farming_1",
        SkyBlockIsland.THE_PARK to "foraging_1",
        SkyBlockIsland.GOLD_MINE to "mining_1",
        SkyBlockIsland.DEEP_CAVERNS to "mining_2",
        SkyBlockIsland.DWARVEN_MINES to "mining_3",
        SkyBlockIsland.GLACITE_TUNNELS to "mining_3",
        SkyBlockIsland.CRYSTAL_HOLLOWS to "crystal_hollows",
        SkyBlockIsland.MINESHAFT to "mineshaft",
        SkyBlockIsland.SPIDERS_DEN to "combat_1",
        SkyBlockIsland.THE_END to "combat_3",
        SkyBlockIsland.CRIMSON_ISLE to "crimson_isle",
        SkyBlockIsland.GARDEN to "garden",
        SkyBlockIsland.DUNGEON_HUB to "dungeon_hub",
        SkyBlockIsland.CATACOMBS to "dungeon",
        SkyBlockIsland.KUUDRA to "kuudra",
        SkyBlockIsland.RIFT to "rift",
        SkyBlockIsland.BACKWATER_BAYOU to "fishing_1",
        SkyBlockIsland.LOTUS_ATOLL to "lotus_atoll",
        SkyBlockIsland.GALATEA to "foraging_2",
        SkyBlockIsland.TORRHUS_CANYON to "foraging_3",
        SkyBlockIsland.JERRYS_WORKSHOP to "winter",
        SkyBlockIsland.CRITTER_SAFARI to "safari",
    )
    val all: List<String> = modes.values.distinct()
    private val known = all.toSet()
    private val byName = SkyBlockIsland.entries.mapNotNull { island ->
        modes[island]?.let { mode -> listOf(island.name.lowercase() to mode, island.displayName.lowercase() to mode) }
    }.flatten().toMap()

    fun mode(island: SkyBlockIsland): String? = modes[island]

    fun normalize(raw: String): String? {
        val key = raw.trim().lowercase()
        return if (key in known) key else byName[key]
    }

    fun displayName(mode: String): String =
        modes.entries.firstOrNull { it.value == mode }?.key?.displayName ?: mode
}
