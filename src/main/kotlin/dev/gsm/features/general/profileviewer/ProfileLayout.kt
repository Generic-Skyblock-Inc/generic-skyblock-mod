package dev.gsm.features.general.profileviewer

internal object ProfileLayout {
    const val SLOT = 18

    data class Rect(val x: Int, val y: Int, val width: Int, val height: Int) {
        val right: Int get() = x + width
        val bottom: Int get() = y + height

        fun contains(px: Int, py: Int): Boolean = px in x until right && py in y until bottom
    }

    fun panel(screenWidth: Int, screenHeight: Int, margin: Int, maxWidth: Int): Rect {
        val width = (screenWidth - 2 * margin).coerceIn(0, maxWidth)
        return Rect((screenWidth - width) / 2, margin, width, (screenHeight - 2 * margin).coerceAtLeast(0))
    }

    fun flow(widths: List<Int>, x: Int, y: Int, maxWidth: Int, height: Int, gap: Int): List<Rect> {
        var left = x
        var top = y
        return widths.map { requested ->
            val width = requested.coerceIn(0, maxWidth.coerceAtLeast(0))
            if (left > x && left + width > x + maxWidth) {
                left = x
                top += height + gap
            }
            Rect(left, top, width, height).also { left += width + gap }
        }
    }

    fun cycle(index: Int, step: Int, count: Int): Int =
        if (count > 0) (index + step).mod(count) else 0

    fun columns(availableWidth: Int, cell: Int, max: Int): Int = (availableWidth / cell).coerceIn(1, max)

    fun cell(index: Int, columns: Int, x: Int, y: Int): Rect =
        Rect(x + index % columns * SLOT, y + index / columns * SLOT, SLOT, SLOT)
}
