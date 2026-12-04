package dev.gsm.features.farming

import dev.gsm.features.farming.GardenSuiteLogic.Crop
import net.minecraft.client.Minecraft

internal class HeldToolSampler {
    var crop: Crop? = null
        private set
    private var ticks = 0

    fun sample(client: Minecraft): HeldFarmingTool? {
        if (ticks++ % SCAN_TICKS != 0) return null
        val player = client.player ?: return null
        val level = client.level ?: return null
        return FarmingTool.read(player.mainHandItem, level.overworldClockTime).also { crop = it.crop }
    }

    fun clear() {
        crop = null
        ticks = 0
    }

    private companion object {
        const val SCAN_TICKS = 5
    }
}
