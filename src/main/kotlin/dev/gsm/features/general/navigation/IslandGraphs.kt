package dev.gsm.features.general.navigation

import dev.gsm.core.repo.RepoData
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import java.util.concurrent.ConcurrentHashMap

internal object IslandGraphs {
    private val graphNames = mapOf(
        SkyBlockIsland.BACKWATER_BAYOU to "BACKWATER_BAYOU",
        SkyBlockIsland.CRIMSON_ISLE to "CRIMSON_ISLE",
        SkyBlockIsland.CRYSTAL_HOLLOWS to "CRYSTAL_HOLLOWS",
        SkyBlockIsland.DEEP_CAVERNS to "DEEP_CAVERNS",
        SkyBlockIsland.DUNGEON_HUB to "DUNGEON_HUB",
        SkyBlockIsland.DWARVEN_MINES to "DWARVEN_MINES",
        SkyBlockIsland.GALATEA to "GALATEA",
        SkyBlockIsland.GLACITE_TUNNELS to "GLACITE_TUNNELS",
        SkyBlockIsland.GOLD_MINE to "GOLD_MINES",
        SkyBlockIsland.HUB to "HUB",
        SkyBlockIsland.LOTUS_ATOLL to "LOTUS_ATOLL",
        SkyBlockIsland.CRITTER_SAFARI to "SAFARI",
        SkyBlockIsland.SPIDERS_DEN to "SPIDER_DEN",
        SkyBlockIsland.THE_END to "THE_END",
        SkyBlockIsland.FARMING_ISLANDS to "THE_FARMING_ISLANDS",
        SkyBlockIsland.THE_PARK to "THE_PARK",
        SkyBlockIsland.RIFT to "THE_RIFT",
        SkyBlockIsland.TORRHUS_CANYON to "TORRHUS_CANYON",
        SkyBlockIsland.JERRYS_WORKSHOP to "WINTER",
    )

    private val files = ConcurrentHashMap<SkyBlockIsland, RepoData.RepoFile<IslandGraph>>()

    fun graphName(island: SkyBlockIsland): String? = graphNames[island]

    fun hasGraph(island: SkyBlockIsland): Boolean = island in graphNames

    fun preload(island: SkyBlockIsland) {
        file(island)?.refreshIfDue()
    }

    fun graph(island: SkyBlockIsland): IslandGraph? = file(island)?.value

    private fun file(island: SkyBlockIsland): RepoData.RepoFile<IslandGraph>? {
        val name = graphNames[island] ?: return null
        return files.computeIfAbsent(island) {
            SkyHanniRepo.data.file("constants/island_graphs/$name.json", IslandGraphParser::parse)
        }
    }
}
