package dev.gsm.features.dungeons

import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.util.ContainerOverlays
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import kotlin.math.roundToInt

internal enum class TerminalLook(val label: String, val painter: TerminalLookPainter) {
    TILES("Tiles", BoardLook.tiles),
    GLASS("Glass", BoardLook.glass),
    OUTLINE("Outline", OutlineLook);

    companion object {
        val labels = entries.map(TerminalLook::label)

        fun of(label: String): TerminalLook = entries.firstOrNull { it.label == label } ?: TILES
    }
}

internal class TerminalLookFrame(
    val type: TerminalType,
    val layout: TerminalGridLayout,
    val hints: List<TerminalHints.Hint>,
    val slots: List<TerminalSlot?>,
    val melody: MelodyState?,
    val aids: TerminalAids,
    val accent: Int,
    val mouseX: Int,
    val mouseY: Int,
) {
    fun hovers(cell: TerminalCell): Boolean = cell.contains(mouseX, mouseY)

    fun pendingLabel(slot: Int): String? = TerminalCellViews.view(type, slots.getOrNull(slot), null).label
}

internal class TerminalBoardView(val layout: TerminalGridLayout, val slots: List<TerminalSlot?>, val hints: List<TerminalHints.Hint>)

internal interface TerminalLookPainter {
    fun gap(cell: Int): Int

    fun paint(canvas: LookCanvas, frame: TerminalLookFrame)
}

internal object MelodyCells {
    private const val CHEST_WIDTH = 9
    const val BUTTON_COLUMN = 7
    val laneRows = 1..3
    val laneColumns = 1..5
    val markerRows = listOf(0, 4)

    fun slot(row: Int, column: Int): Int = row * CHEST_WIDTH + column
}

internal class LookCanvas(val graphics: GuiGraphicsExtractor, private val font: Font) {
    private val pixelsPerUnit = Minecraft.getInstance().window.guiScale.coerceAtLeast(1)

    fun fill(cell: TerminalCell, color: Int, radius: Float = 0f) =
        RoundedBoxes.fill(graphics, cell.x, cell.y, cell.x + cell.size, cell.y + cell.size, color, radius)

    fun outline(cell: TerminalCell, color: Int, radius: Float = 0f) =
        RoundedBoxes.outline(graphics, cell.x, cell.y, cell.size, cell.size, color, radius)

    fun hover(frame: TerminalLookFrame, cell: TerminalCell, radius: Float = 0f) {
        if (frame.aids.hoverOutline && frame.hovers(cell)) TerminalSpeedAids.drawHoverOutline(graphics, cell.x, cell.y, cell.size, radius)
    }

    fun label(cell: TerminalCell, text: String, color: Int, shadow: Boolean) {
        val scale = crisp(cell.size / LABEL_CELL)
        val x = cell.x + (cell.size - textWidth(text, scale)) / 2f
        text(text, x, cell.y + (cell.size - DIGIT_HEIGHT * scale) / 2f, scale, color, shadow)
    }

    fun text(text: String, x: Float, y: Float, scale: Float, color: Int, shadow: Boolean) {
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(snap(x), snap(y))
        pose.scale(scale, scale)
        graphics.text(font, text, 0, 0, color, shadow)
        pose.popMatrix()
    }

    fun textWidth(text: String, scale: Float): Float = (font.width(text) - GLYPH_SPACING) * scale

    fun crisp(scale: Float): Float = (scale * pixelsPerUnit).roundToInt().coerceAtLeast(1) / pixelsPerUnit.toFloat()

    private fun snap(position: Float): Float = (position * pixelsPerUnit).roundToInt() / pixelsPerUnit.toFloat()

    companion object {
        const val DIGIT_HEIGHT = 7
        private const val LABEL_CELL = 18f
        private const val GLYPH_SPACING = 1
    }
}

internal object TerminalLooks {
    private const val UNIT_CELL = 18
    private const val PATH_WIDTH = 0.06f
    private const val MIN_PATH_WIDTH = 1f

    fun layout(look: TerminalLook, type: TerminalType, screenWidth: Int, screenHeight: Int, size: Double): TerminalGridLayout {
        val cell = (UNIT_CELL * size).roundToInt()
        val top = ContainerOverlays.MARGIN
        return TerminalGridLayout.centered(TerminalGrid.of(type), 0, top, screenWidth, screenHeight - top, cell, look.painter.gap(cell))
    }

    fun draw(graphics: GuiGraphicsExtractor, font: Font, look: TerminalLook, frame: TerminalLookFrame) {
        look.painter.paint(LookCanvas(graphics, font), frame)
        drawAids(graphics, frame)
    }

    fun label(type: TerminalType, hint: TerminalHints.Hint): String? =
        if (type == TerminalType.RUBIX) hint.delta.toString() else hint.label

    private fun drawAids(graphics: GuiGraphicsExtractor, frame: TerminalLookFrame) {
        val layout = frame.layout
        val half = layout.cellSize / 2f
        val points = frame.aids.path.mapNotNull { slot -> layout.cell(slot)?.let { AidPoint(it.x + half, it.y + half) } }
        if (points.size == frame.aids.path.size) {
            val width = (layout.cellSize * PATH_WIDTH).coerceAtLeast(MIN_PATH_WIDTH)
            TerminalSpeedAids.drawPath(graphics, points, width, layout.cellSize.toFloat())
        }
    }
}
