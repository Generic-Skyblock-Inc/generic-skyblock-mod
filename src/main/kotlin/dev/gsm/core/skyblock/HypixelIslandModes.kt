package dev.gsm.core.skyblock

import dev.gsm.core.skyblock.SkyBlockIsland.BACKWATER_BAYOU
import dev.gsm.core.skyblock.SkyBlockIsland.CATACOMBS
import dev.gsm.core.skyblock.SkyBlockIsland.CRIMSON_ISLE
import dev.gsm.core.skyblock.SkyBlockIsland.CRITTER_SAFARI
import dev.gsm.core.skyblock.SkyBlockIsland.CRYSTAL_HOLLOWS
import dev.gsm.core.skyblock.SkyBlockIsland.DARK_AUCTION
import dev.gsm.core.skyblock.SkyBlockIsland.DEEP_CAVERNS
import dev.gsm.core.skyblock.SkyBlockIsland.DUNGEON_HUB
import dev.gsm.core.skyblock.SkyBlockIsland.DWARVEN_MINES
import dev.gsm.core.skyblock.SkyBlockIsland.FARMING_ISLANDS
import dev.gsm.core.skyblock.SkyBlockIsland.GALATEA
import dev.gsm.core.skyblock.SkyBlockIsland.GARDEN
import dev.gsm.core.skyblock.SkyBlockIsland.GLACITE_TUNNELS
import dev.gsm.core.skyblock.SkyBlockIsland.GOLD_MINE
import dev.gsm.core.skyblock.SkyBlockIsland.HUB
import dev.gsm.core.skyblock.SkyBlockIsland.JERRYS_WORKSHOP
import dev.gsm.core.skyblock.SkyBlockIsland.KUUDRA
import dev.gsm.core.skyblock.SkyBlockIsland.LOTUS_ATOLL
import dev.gsm.core.skyblock.SkyBlockIsland.MINESHAFT
import dev.gsm.core.skyblock.SkyBlockIsland.PRIVATE_ISLAND
import dev.gsm.core.skyblock.SkyBlockIsland.RIFT
import dev.gsm.core.skyblock.SkyBlockIsland.SPIDERS_DEN
import dev.gsm.core.skyblock.SkyBlockIsland.THE_END
import dev.gsm.core.skyblock.SkyBlockIsland.THE_PARK
import dev.gsm.core.skyblock.SkyBlockIsland.TORRHUS_CANYON

internal object HypixelIslandModes {
    private val islands = mapOf(
        "dynamic" to PRIVATE_ISLAND,
        "hub" to HUB,
        "dark_auction" to DARK_AUCTION,
        "farming_1" to FARMING_ISLANDS,
        "garden" to GARDEN,
        "foraging_1" to THE_PARK,
        "foraging_2" to GALATEA,
        "foraging_3" to TORRHUS_CANYON,
        "mining_1" to GOLD_MINE,
        "mining_2" to DEEP_CAVERNS,
        "mining_3" to DWARVEN_MINES,
        "crystal_hollows" to CRYSTAL_HOLLOWS,
        "mineshaft" to MINESHAFT,
        "combat_1" to SPIDERS_DEN,
        "combat_3" to THE_END,
        "crimson_isle" to CRIMSON_ISLE,
        "dungeon_hub" to DUNGEON_HUB,
        "dungeon" to CATACOMBS,
        "kuudra" to KUUDRA,
        "rift" to RIFT,
        "fishing_1" to BACKWATER_BAYOU,
        "lotus_atoll" to LOTUS_ATOLL,
        "winter" to JERRYS_WORKSHOP,
        "safari" to CRITTER_SAFARI,
    )

    fun island(mode: String?): SkyBlockIsland? = islands[mode]

    fun resolve(mode: String?, textIsland: SkyBlockIsland): SkyBlockIsland {
        val modeIsland = island(mode) ?: return textIsland
        return if (modeIsland == DWARVEN_MINES && textIsland == GLACITE_TUNNELS) GLACITE_TUNNELS else modeIsland
    }
}
