package dev.gsm.features.general

import com.google.common.collect.MapMaker
import dev.gsm.GsmMod
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.stripFormatting
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.CustomData

@GsmFeature
internal object ArrowFix : Feature(
    "arrow_fix", "Arrow Fix", "disables bow pullback animation on shortbows", Category.RENDER,
) {
    private val shortbowCache = MapMaker().weakKeys().makeMap<CustomData, Boolean>()

    @JvmStatic
    fun stopsPullback(stack: ItemStack): Boolean {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock || !stack.`is`(Items.BOW)) return false
        val customData = stack.get(DataComponents.CUSTOM_DATA) ?: return false
        return shortbowCache.computeIfAbsent(customData) {
            ArrowFixLogic.isShortbow(SkyBlockItemUtil.metadata(stack).lore)
        }
    }
}

internal object ArrowFixLogic {
    fun isShortbow(lore: List<String>): Boolean =
        lore.any { stripFormatting(it).trim().startsWith("Shortbow:", ignoreCase = true) }
}
