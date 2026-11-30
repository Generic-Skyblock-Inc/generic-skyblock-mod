package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.render.ItemRarity
import dev.gsm.util.ColorUtil
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.world.item.ItemStack
import kotlin.math.roundToInt

internal object HotbarRarity : Feature(
    "hotbar_rarity", "Hotbar Rarity", "tints hotbar slots by rarity", Category.RENDER,
) {
    private const val SLOT_SIZE = 16
    private val opacity = slider("opacity", "Opacity", 0.4, 0.1..0.8)

    @JvmStatic
    fun beforeSlot(graphics: GuiGraphicsExtractor, x: Int, y: Int, stack: ItemStack) {
        if (!enabled || stack.isEmpty || !GsmMod.skyBlock.inSkyBlock) return
        val color = ItemRarity.tintFor(SkyBlockItemUtil.metadata(stack)) ?: return
        graphics.fill(x, y, x + SLOT_SIZE, y + SLOT_SIZE, ColorUtil.withAlpha(color, (opacity.value * 255).roundToInt()))
    }
}
