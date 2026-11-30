package dev.gsm.features.farming

internal object PlotsWidgetLogic {
    data class Cell(
        val index: Int,
        val plot: String,
        val label: String,
        val infested: Boolean,
        val pests: Int?,
        val spray: GardenSprays.Spray?,
        val current: Boolean,
    )

    data class Bounds(val x: Int, val y: Int, val width: Int, val height: Int)

    const val BARN = "The Barn"
    const val SIZE = 5
    const val CELL = 18
    const val PADDING = 5
    const val HEADER = 12
    const val GAP = 4
    const val WIDTH = SIZE * CELL + 2 * PADDING
    const val HEIGHT = HEADER + SIZE * CELL + 2 * PADDING

    private val layout = listOf(
        "21", "13", "9", "14", "22",
        "15", "5", "1", "6", "16",
        "10", "2", BARN, "3", "11",
        "17", "7", "4", "8", "18",
        "23", "19", "12", "20", "24",
    )

    fun plotAt(index: Int): String? = layout.getOrNull(index)

    fun indexOf(plot: String): Int? = layout.indexOf(normalize(plot)).takeIf { it >= 0 }

    fun teleportCommand(plot: String): String = "plottp ${if (normalize(plot) == BARN) "barn" else plot.trim()}"

    fun cells(
        infested: Collection<String>, counts: Map<String, Int>, sprays: Map<String, GardenSprays.Spray>, current: String?,
    ): List<Cell> {
        val pests = infested.mapTo(HashSet(), ::normalize)
        val known = counts.mapKeys { normalize(it.key) }
        val sprayed = sprays.mapKeys { normalize(it.key) }
        val here = current?.let(::normalize)
        return layout.mapIndexed { index, plot ->
            val count = known[plot]?.takeIf { it > 0 }
            Cell(
                index, plot, if (plot == BARN) "B" else plot, plot in pests || count != null, count, sprayed[plot], plot == here,
            )
        }
    }

    fun place(containerLeft: Int, containerTop: Int, containerWidth: Int, screenWidth: Int, screenHeight: Int): Bounds? {
        if (screenHeight < HEIGHT) return null
        val right = containerLeft + containerWidth + GAP
        val x = when {
            right + WIDTH <= screenWidth -> right
            containerLeft - GAP - WIDTH >= 0 -> containerLeft - GAP - WIDTH
            else -> return null
        }
        return Bounds(x, containerTop.coerceIn(0, screenHeight - HEIGHT), WIDTH, HEIGHT)
    }

    fun cellAt(bounds: Bounds, mouseX: Double, mouseY: Double): Int? {
        val localX = mouseX - bounds.x - PADDING
        val localY = mouseY - bounds.y - PADDING - HEADER
        if (localX < 0 || localY < 0) return null
        val column = (localX / CELL).toInt()
        val row = (localY / CELL).toInt()
        if (column >= SIZE || row >= SIZE) return null
        return row * SIZE + column
    }

    fun cellX(bounds: Bounds, index: Int): Int = bounds.x + PADDING + (index % SIZE) * CELL

    fun cellY(bounds: Bounds, index: Int): Int = bounds.y + PADDING + HEADER + (index / SIZE) * CELL

    class PestCounts {
        private val counts = linkedMapOf<String, Int>()

        val known: Map<String, Int> get() = counts

        fun observe(current: GardenParsers.PlotPests?, infested: Collection<String>) {
            val pests = infested.mapTo(HashSet(), ::normalize)
            counts.keys.retainAll(pests)
            val plot = current?.name?.let(::normalize) ?: return
            val count = current.count
            when {
                count != null && count > 0 -> counts[plot] = count
                plot !in pests -> counts.remove(plot)
            }
        }

        fun reset() = counts.clear()
    }

    fun normalize(plot: String): String {
        val name = plot.trim().removePrefix("Plot - ").trim()
        return if (name.equals(BARN, true) || name.equals("Barn", true)) BARN else name
    }
}
