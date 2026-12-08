package dev.gsm.features.dungeons

import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.util.ColorUtil
import net.minecraft.client.gui.GuiGraphicsExtractor
import kotlin.math.atan2
import kotlin.math.hypot

internal data class TerminalAids(
    val path: List<Int> = emptyList(),
    val brightSlot: Int? = null,
    val hoverOutline: Boolean = false,
) {
    fun dims(slot: Int): Boolean = brightSlot != null && slot != brightSlot

    fun tint(slot: Int, color: Int): Int = if (dims(slot)) TerminalSpeedAids.dimmed(color) else color
}

internal data class AidPoint(val x: Float, val y: Float)

internal enum class MelodyBeat { TWO_AWAY, ONE_AWAY, ALIGNED }

internal class MelodyMetronome {
    private var lastPointer: Int? = null
    private var direction = 1

    fun beat(state: MelodyState?): MelodyBeat? {
        val pointer = state?.pointer ?: return null
        val previous = lastPointer
        if (pointer == previous) return null
        if (previous != null && previous / CHEST_WIDTH == pointer / CHEST_WIDTH) {
            direction = if (pointer % CHEST_WIDTH > previous % CHEST_WIDTH) 1 else -1
        }
        lastPointer = pointer
        return when (TerminalSpeedAids.melodyStepsUntilAligned(pointer % CHEST_WIDTH, direction, state.targetColumn)) {
            0 -> MelodyBeat.ALIGNED
            1 -> MelodyBeat.ONE_AWAY
            2 -> MelodyBeat.TWO_AWAY
            else -> null
        }
    }

    private companion object {
        const val CHEST_WIDTH = 9
    }
}

internal object TerminalSpeedAids {
    private const val MELODY_FIRST_COLUMN = 1
    private const val MELODY_LAST_COLUMN = 5
    private const val MELODY_CYCLE_STEPS = 2 * (MELODY_LAST_COLUMN - MELODY_FIRST_COLUMN)
    const val DIM_ALPHA = 0.45f
    private const val FIRST_PITCH = 0.85f
    private const val PITCH_RANGE = 0.70f
    const val LAST_CLICK_PITCH = 1.9f
    private const val NEXT_LINE = 0xE6FFFFFF.toInt()
    private const val LATER_LINE = 0x59FFFFFF
    private const val PATH_INSET = 0.5f
    private const val SHORTEST_LINE = 0.3f
    private const val OUTLINE = 0xFFFFFFFF.toInt()

    fun dimmed(argb: Int): Int = ColorUtil.scaleAlpha(argb, DIM_ALPHA)

    fun risingPitch(remainingAfterClick: Int, totalClicks: Int): Float {
        if (remainingAfterClick == 1) return LAST_CLICK_PITCH
        val done = (totalClicks - remainingAfterClick).coerceAtLeast(0)
        val progress = if (totalClicks > 1) (done.toFloat() / (totalClicks - 1)).coerceIn(0f, 1f) else 1f
        return FIRST_PITCH + PITCH_RANGE * progress
    }

    fun melodyStepsUntilAligned(pointerColumn: Int, direction: Int, targetColumn: Int): Int? {
        val columns = MELODY_FIRST_COLUMN..MELODY_LAST_COLUMN
        if (pointerColumn !in columns || targetColumn !in columns) return null
        var column = pointerColumn
        var step = if (direction >= 0) 1 else -1
        var steps = 0
        while (column != targetColumn && steps <= MELODY_CYCLE_STEPS) {
            if (column + step !in columns) step = -step
            column += step
            steps++
        }
        return steps.takeIf { column == targetColumn }
    }

    fun drawPath(graphics: GuiGraphicsExtractor, points: List<AidPoint>, width: Float, cellSize: Float) {
        if (points.size < 2) return
        if (points.size >= 3) drawLine(graphics, points[1], points[2], width, cellSize, LATER_LINE)
        drawLine(graphics, points[0], points[1], width, cellSize, NEXT_LINE)
    }

    fun drawHoverOutline(graphics: GuiGraphicsExtractor, x: Int, y: Int, size: Int, radius: Float = 0f) =
        RoundedBoxes.outline(graphics, x, y, size, size, OUTLINE, radius)

    private fun drawLine(graphics: GuiGraphicsExtractor, from: AidPoint, to: AidPoint, width: Float, cellSize: Float, color: Int) {
        val dx = to.x - from.x
        val dy = to.y - from.y
        val inset = cellSize * PATH_INSET
        val length = hypot(dx, dy) - 2 * inset
        if (length < cellSize * SHORTEST_LINE) return
        val pose = graphics.pose()
        pose.pushMatrix()
        pose.translate(from.x, from.y)
        pose.rotate(atan2(dy, dx))
        pose.translate(inset, -width / 2f)
        pose.scale(length, width)
        graphics.fill(0, 0, 1, 1, color)
        pose.popMatrix()
    }
}
