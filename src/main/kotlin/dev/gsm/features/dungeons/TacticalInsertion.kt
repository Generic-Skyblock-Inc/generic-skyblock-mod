package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.util.ARGB

@GsmFeature
internal object TacticalInsertion : Feature(
    "tactical_insertion", "Tactical Insertion", "marks the block you teleport back to", Category.DUNGEONS,
    islands = emptySet(), defaultEnabled = true,
) {
    private val startBox = toggle("tac_start_box", "Mark Start Block", true)
    private val startBoxColor = color("tac_box_color", "Start Block Color", 0xFF55FFFF.toInt(), visibleWhen = { startBox.value })

    private const val FILL_ALPHA = 0x40

    init {
        TacticalInsertionTeleport.trackWhile { enabled && startBox.value }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
    }

    private fun render(event: WorldRenderEvent) {
        if (!startBox.value || !GsmMod.skyBlock.inSkyBlock) return
        val block = TacticalInsertionTeleport.returnBlock() ?: return
        WorldRenderUtil.drawGizmos(event.context) {
            val color = ARGB.opaque(startBoxColor.value)
            WorldRenderUtil.emitBlockBox(this, block.x, block.y, block.z, color, ColorUtil.withAlpha(color, FILL_ALPHA))
        }
    }
}
