package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.BlockOutlineEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.shapes.VoxelShape

@GsmFeature
internal object BlockOverlay : Feature(
    "block_overlay", "Block Overlay", "custom outline and fill on the block you look at", Category.RENDER,
) {
    private val style = dropdown("style", "Style", BlockOverlayStyle.entries.map(BlockOverlayStyle::label), BlockOverlayStyle.BOTH.label)
    private val strokeColor = color("stroke_color", "Outline Color", 0xFF72DDB3.toInt(), visibleWhen = { style.value != BlockOverlayStyle.FILLED.label })
    private val fillColor = color("fill_color", "Fill Color", 0x3872DDB3, visibleWhen = { style.value != BlockOverlayStyle.OUTLINE.label })
    private val lineWidth = stepper("line_width", "Line Width", 2.0, 1.0..6.0, 0.5, visibleWhen = { style.value != BlockOverlayStyle.FILLED.label }) { "%.1f".format(it) }

    private var targetPos: BlockPos? = null
    private var targetShape: VoxelShape? = null

    init {
        listen<BlockOutlineEvent>(GsmMod.events, priority = -10) { event ->
            if (event.hidden) {
                targetPos = null
                targetShape = null
                return@listen
            }
            targetPos = event.pos
            targetShape = event.shape
            event.hide()
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        targetPos = null
        targetShape = null
    }

    private fun render(event: WorldRenderEvent) {
        val pos = targetPos ?: return
        val shape = targetShape ?: return
        targetPos = null
        targetShape = null
        val mode = BlockOverlayStyle.fromLabel(style.value)
        val stroke = if (mode != BlockOverlayStyle.FILLED) strokeColor.value else 0
        val fill = if (mode != BlockOverlayStyle.OUTLINE) ColorUtil.withAlpha(fillColor.value, ColorUtil.alpha(fillColor.value).coerceAtLeast(0x18)) else 0
        val width = lineWidth.value.toFloat()
        WorldRenderUtil.drawGizmos(event.context) {
            for (box in shape.toAabbs()) {
                WorldRenderUtil.emitBox(this, box.move(pos), stroke, fill, width)
            }
        }
    }
}

internal enum class BlockOverlayStyle(val label: String) {
    OUTLINE("outline"),
    FILLED("filled"),
    BOTH("both");

    companion object {
        fun fromLabel(label: String): BlockOverlayStyle = entries.firstOrNull { it.label == label } ?: BOTH
    }
}
