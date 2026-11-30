package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.highlightSlot
import kotlin.math.roundToInt

internal object ItemRarity : Feature(
    "item_rarity", "Item Rarity", "tints item slots by rarity", Category.RENDER,
) {
    private val opacity = slider("opacity", "Opacity", 0.28, 0.1..0.65)
    private val border = toggle("border", "Show border")
    private val colors = mapOf(
        "COMMON" to 0xFFFFFF, "UNCOMMON" to 0x55FF55, "RARE" to 0x5555FF,
        "EPIC" to 0xAA00AA, "LEGENDARY" to 0xFFAA00, "MYTHIC" to 0xFF55FF,
        "DIVINE" to 0x55FFFF, "SPECIAL" to 0xFF5555, "VERY SPECIAL" to 0xFF5555,
        "ULTIMATE" to 0xAA0000,
    )

    init {
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events, priority = -100) { event ->
            val alpha = (opacity.value * 255).roundToInt()
            val borderAlpha = if (border.value) (alpha * 2).coerceAtMost(255) else 0
            for (slot in event.screen.menu.slots) {
                if (!slot.isActive || !slot.hasItem()) continue
                val color = tintFor(SkyBlockItemUtil.metadata(slot.item)) ?: continue
                event.highlightSlot(slot, color, fillAlpha = alpha, borderAlpha = borderAlpha)
            }
        }
    }

    internal fun tintFor(item: SkyBlockItemUtil.Metadata): Int? = if (item.id == null) null else colors[item.rarity]
}
