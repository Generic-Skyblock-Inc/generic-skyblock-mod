package dev.gsm.features.farming

import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.util.SwapGrace
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft

internal class HeldToolSampler {
    private val recentCrop = SwapGrace<Crop>()
    val crop: Crop? get() = recentCrop.value(nowMs())
    var current: Crop? = null
        private set
    private var ticks = 0

    fun sample(client: Minecraft): HeldFarmingTool? {
        if (ticks++ % SCAN_TICKS != 0) return null
        val player = client.player ?: return null
        val level = client.level ?: return null
        return FarmingTool.read(player.mainHandItem, level.overworldClockTime).also {
            current = it.crop
            recentCrop.update(it.crop, nowMs())
        }
    }

    fun clear() {
        recentCrop.clear()
        current = null
        ticks = 0
    }

    private companion object {
        const val SCAN_TICKS = 5
    }
}
