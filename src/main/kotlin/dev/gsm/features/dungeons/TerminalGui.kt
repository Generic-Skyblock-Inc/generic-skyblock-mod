package dev.gsm.features.dungeons

import dev.gsm.ui.skija.UiTheme

internal data class TerminalGrid(val rows: Int, val columns: Int, val firstRow: Int, val firstColumn: Int) {
    fun slot(row: Int, column: Int): Int = (firstRow + row) * CHEST_WIDTH + firstColumn + column

    companion object {
        private const val CHEST_WIDTH = 9

        fun of(type: TerminalType): TerminalGrid = when (type) {
            TerminalType.PANES -> TerminalGrid(3, 5, 1, 2)
            TerminalType.RUBIX -> TerminalGrid(3, 3, 1, 3)
            TerminalType.NUMBERS -> TerminalGrid(2, 7, 1, 1)
            TerminalType.STARTS_WITH -> TerminalGrid(3, 7, 1, 1)
            TerminalType.SELECT -> TerminalGrid(4, 7, 1, 1)
            TerminalType.MELODY -> TerminalGrid(5, 7, 0, 1)
        }
    }
}

internal data class TerminalCell(val slot: Int, val x: Int, val y: Int, val size: Int) {
    fun contains(px: Int, py: Int): Boolean = px in x until x + size && py in y until y + size
}

internal class TerminalGridLayout private constructor(val x: Int, val y: Int, val width: Int, val height: Int, val cells: List<TerminalCell>) {
    val cellSize: Int get() = cells.first().size

    fun slotAt(px: Int, py: Int): Int? = cells.firstOrNull { it.contains(px, py) }?.slot

    fun cell(slot: Int): TerminalCell? = cells.firstOrNull { it.slot == slot }

    companion object {
        const val PADDING = 6
        private const val MIN_CELL = 10

        fun centered(grid: TerminalGrid, left: Int, top: Int, areaWidth: Int, areaHeight: Int, preferredCell: Int, gap: Int): TerminalGridLayout {
            val fitWidth = (areaWidth - 2 * PADDING + gap) / grid.columns - gap
            val fitHeight = (areaHeight - 2 * PADDING + gap) / grid.rows - gap
            val cell = minOf(preferredCell, fitWidth, fitHeight).coerceAtLeast(MIN_CELL)
            val width = grid.columns * (cell + gap) - gap
            val height = grid.rows * (cell + gap) - gap
            val x = left + (areaWidth - width) / 2
            val y = top + (areaHeight - height) / 2
            val cells = (0 until grid.rows).flatMap { row ->
                (0 until grid.columns).map { column ->
                    TerminalCell(grid.slot(row, column), x + column * (cell + gap), y + row * (cell + gap), cell)
                }
            }
            return TerminalGridLayout(x, y, width, height, cells)
        }
    }
}

internal data class TerminalCellView(val fill: Int, val label: String?)

internal object TerminalCellViews {
    val emptyFill: Int get() = UiTheme.raised
    const val MELODY_COLUMN_FILL = 0xFFAA00AA.toInt()
    private const val NEXT_ALPHA = 0xFF
    private const val LATER_ALPHA = 0x80
    private const val RGB = 0x00FFFFFF

    fun view(type: TerminalType, slot: TerminalSlot?, hint: TerminalHints.Hint?): TerminalCellView {
        if (hint != null) {
            val alpha = if (hint.correctClick) NEXT_ALPHA else LATER_ALPHA
            return TerminalCellView(hint.color and RGB or (alpha shl 24), hint.label)
        }
        return when {
            slot == null -> TerminalCellView(emptyFill, null)
            type == TerminalType.NUMBERS && slot.item == "red_stained_glass_pane" && !slot.enchanted ->
                TerminalCellView(emptyFill, slot.count.toString())
            type == TerminalType.MELODY && slot.item == "magenta_stained_glass_pane" -> TerminalCellView(MELODY_COLUMN_FILL, null)
            else -> TerminalCellView(emptyFill, null)
        }
    }
}
