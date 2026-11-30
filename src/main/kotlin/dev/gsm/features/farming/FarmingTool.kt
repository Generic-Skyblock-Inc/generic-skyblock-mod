package dev.gsm.features.farming

import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack

internal data class HeldFarmingTool(val key: String?, val crop: Crop?, val counter: Long?)

internal object FarmingTool {
    private val counterKeys = listOf("farmed_cultivating", "mined_crops")

    fun read(stack: ItemStack, dayTime: Long): HeldFarmingTool {
        val metadata = SkyBlockItemUtil.metadata(stack)
        val crop = FarmingStatsLogic.toolCrop(metadata.id, FarmingStatsLogic.isNight(dayTime))
        return HeldFarmingTool(metadata.uuid ?: metadata.id, crop, counter(stack))
    }

    private fun counter(stack: ItemStack): Long? {
        val custom = stack.get(DataComponents.CUSTOM_DATA)?.copyTag() ?: return null
        return counterKeys.firstNotNullOfOrNull { key -> custom.getLong(key).orElse(null) }
    }
}

internal fun FarmingStatsLogic.CropSpeeds.observe(tool: HeldFarmingTool, now: Long): Long =
    observe(tool.key, tool.crop, tool.counter, now)
