package dev.gsm.features.dungeons

import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil
import kotlin.math.roundToInt

private const val WARM = 0xFFE7B878.toInt()
private const val MELODY_READY = 0xFF55FF55.toInt()
private val orderStrengths = listOf(1f, 0.72f, 0.48f)

private fun orderStrength(rank: Int): Float = orderStrengths.getOrElse(rank) { orderStrengths.last() }

internal class BoardStyle(
    val panel: Int,
    val border: Int,
    val well: Int,
    val fadeTo: Int,
    val gap: (cell: Int) -> Int,
    val accent: (TerminalLookFrame) -> Int,
)

internal class BoardLook(private val style: BoardStyle) : TerminalLookPainter {
    override fun gap(cell: Int): Int = style.gap(cell)

    override fun paint(canvas: LookCanvas, frame: TerminalLookFrame) {
        val layout = frame.layout
        val padding = TerminalGridLayout.PADDING
        val right = layout.x + layout.width + padding
        val bottom = layout.y + layout.height + padding
        RoundedBoxes.outlined(
            canvas.graphics, layout.x - padding, layout.y - padding, right, bottom, style.panel, style.border, PANEL_RADIUS,
        )
        val hints = frame.hints.associateBy { it.index }
        val melody = frame.melody.takeIf { frame.type == TerminalType.MELODY }
        val radius = (layout.cellSize * CELL_ROUNDING).coerceAtMost(MAX_CELL_RADIUS)
        for (cell in layout.cells) {
            val hint = hints[cell.slot]
            val activeMelody = melody?.takeIf { cell.slot == it.button }
            val fill = when {
                activeMelody != null -> if (activeMelody.aligned) MELODY_READY else UiTheme.blend(style.fadeTo, WARM, MELODY_WAIT_STRENGTH)
                hint != null -> target(frame, hint)
                frame.type == TerminalType.MELODY && frame.slots.getOrNull(cell.slot)?.item == MELODY_MARKER -> WARM
                else -> style.well
            }
            canvas.fill(cell, fill, radius)
            if (activeMelody != null && !activeMelody.aligned) canvas.outline(cell, WARM, radius)
            if (frame.hovers(cell)) canvas.fill(cell, HOVER_TINT, radius)
            if (hint != null || activeMelody != null) {
                canvas.hover(frame, cell, radius)
                hint?.label?.let { canvas.label(cell, it, UiTheme.inkOn(fill), shadow = false) }
            } else {
                frame.pendingLabel(cell.slot)?.let { canvas.label(cell, it, UiTheme.muted, shadow = false) }
            }
        }
    }

    private fun target(frame: TerminalLookFrame, hint: TerminalHints.Hint): Int {
        val color = when {
            frame.type == TerminalType.RUBIX && hint.delta < 0 -> WARM
            frame.type == TerminalType.NUMBERS -> ColorUtil.withAlpha(hint.color, 0xFF)
            else -> style.accent(frame)
        }
        val strength = when {
            frame.type == TerminalType.NUMBERS -> orderStrength(hint.rank)
            frame.type == TerminalType.MELODY && !hint.correctClick -> MELODY_POINTER_STRENGTH
            else -> 1f
        }
        val dim = if (frame.aids.dims(hint.index)) TerminalSpeedAids.DIM_ALPHA else 1f
        return UiTheme.blend(style.fadeTo, color, strength * dim)
    }

    companion object {
        private const val HOVER_TINT = 0x40FFFFFF
        private const val PANEL_RADIUS = 4f
        private const val CELL_ROUNDING = 1f / 9f
        private const val MAX_CELL_RADIUS = 3f
        private const val MELODY_POINTER_STRENGTH = 0.5f
        private const val MELODY_WAIT_STRENGTH = 0.45f
        private const val MELODY_MARKER = "magenta_stained_glass_pane"
        private const val TILES_GAP = 2
        private const val GLASS_PANEL = 0x8C101216.toInt()
        private const val GLASS_BORDER = 0x33FFFFFF
        private const val GLASS_WELL = 0x16FFFFFF
        private const val GLASS_FADE = 0xFF2A2D33.toInt()
        private const val GLASS_GAP = 1f / 9f

        val tiles = BoardLook(
            BoardStyle(UiTheme.panel, UiTheme.outline, UiTheme.selected, UiTheme.selected, { TILES_GAP }, TerminalLookFrame::accent),
        )
        val glass = BoardLook(
            BoardStyle(
                GLASS_PANEL, GLASS_BORDER, GLASS_WELL, GLASS_FADE,
                { cell -> (cell * GLASS_GAP).roundToInt().coerceAtLeast(TILES_GAP) }, TerminalLookFrame::accent,
            ),
        )
    }
}

internal object OutlineLook : TerminalLookPainter {
    private const val CORAL = 0xFFFF8A65.toInt()
    private const val LANE = 0x40FFFFFF
    private const val BACKING = 0xB3101216.toInt()
    private const val FILL_ALPHA = 0.38f
    private const val GAP = 1f / 6f
    private const val ROUNDING = 0.18f
    private const val MIN_GAP = 3

    override fun gap(cell: Int): Int = (cell * GAP).roundToInt().coerceAtLeast(MIN_GAP)

    override fun paint(canvas: LookCanvas, frame: TerminalLookFrame) {
        val layout = frame.layout
        val radius = layout.cellSize * ROUNDING
        if (frame.type == TerminalType.MELODY) {
            paintMelody(canvas, frame, radius)
            return
        }
        val hints = frame.hints.associateBy { it.index }
        for (cell in layout.cells) {
            val hint = hints[cell.slot]
            if (hint == null) {
                frame.pendingLabel(cell.slot)?.let { canvas.label(cell, it, UiTheme.muted, shadow = true) }
                continue
            }
            val color = when {
                frame.type == TerminalType.RUBIX && hint.delta < 0 -> CORAL
                frame.type == TerminalType.NUMBERS -> ColorUtil.withAlpha(hint.color, 0xFF)
                else -> frame.accent
            }
            val strength = if (frame.type == TerminalType.NUMBERS) orderStrength(hint.rank) else 1f
            val edge = frame.aids.tint(hint.index, ColorUtil.scaleAlpha(color, strength))
            val solid = frame.type == TerminalType.NUMBERS && hint.rank == 0 && !frame.aids.dims(hint.index)
            chip(canvas, cell, edge, radius, solid)
            canvas.hover(frame, cell, radius)
            TerminalLooks.label(frame.type, hint)?.let {
                canvas.label(cell, it, if (solid) UiTheme.inkOn(edge) else UiTheme.text, shadow = !solid)
            }
        }
    }

    private fun paintMelody(canvas: LookCanvas, frame: TerminalLookFrame, radius: Float) {
        val layout = frame.layout
        val state = frame.melody
        for (row in MelodyCells.laneRows) {
            for (column in MelodyCells.laneColumns + MelodyCells.BUTTON_COLUMN) {
                val cell = layout.cell(MelodyCells.slot(row, column)) ?: continue
                when (cell.slot) {
                    state?.pointer -> chip(canvas, cell, frame.accent, radius, solid = true)
                    state?.button -> {
                        val color = if (state.aligned) MELODY_READY else CORAL
                        chip(canvas, cell, color, radius, solid = state.aligned)
                        canvas.hover(frame, cell, radius)
                    }
                    else -> canvas.outline(cell, LANE, radius)
                }
            }
        }
        if (state == null) return
        for (row in MelodyCells.markerRows) {
            layout.cell(MelodyCells.slot(row, state.targetColumn))?.let { chip(canvas, it, CORAL, radius, solid = false) }
        }
    }

    private fun chip(canvas: LookCanvas, cell: TerminalCell, color: Int, radius: Float, solid: Boolean) {
        if (solid) {
            canvas.fill(cell, color, radius)
            return
        }
        canvas.fill(cell, ColorUtil.scaleAlpha(BACKING, (color ushr 24) / 255f), radius)
        canvas.fill(cell, ColorUtil.scaleAlpha(color, FILL_ALPHA), radius)
        canvas.outline(cell, color, radius)
    }
}
