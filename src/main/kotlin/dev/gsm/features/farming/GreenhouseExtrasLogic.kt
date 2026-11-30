package dev.gsm.features.farming

import dev.gsm.util.stripFormatting
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot

internal object GreenhouseExtrasLogic {
    const val DIAGNOSTICS_TITLE = "Crop Diagnostics"
    const val GROWTH_SLOT = 20
    const val PHANTOMLEAF_Y = 74
    private const val PHANTOM_RANGE = 30
    private const val PHANTOM_TOLERANCE = 0.001
    private val nextStage = Regex("""Next Stage:\s*((?:\d+[dhms]\s*)+)""")

    enum class PhantomleafEvent { START, END }

    data class Cell(val x: Int, val z: Int)

    fun nextStageMillis(lore: List<String>): Long? = lore.firstNotNullOfOrNull { line ->
        nextStage.find(stripFormatting(line))?.groupValues?.get(1)?.trim()?.let(GardenSuiteLogic::duration)
    }

    fun phantomleafEvent(raw: String): PhantomleafEvent? {
        val text = stripFormatting(raw)
        return when {
            "Phantomleaf: Poof! Try and find me!" in text -> PhantomleafEvent.START
            "Phantomleaf: You found me!" in text || "Phantomleaf: That's not me! Better luck next time!" in text -> PhantomleafEvent.END
            else -> null
        }
    }

    fun isPhantomleafPing(sound: String, pitch: Float): Boolean = sound == "block.note_block.basedrum" && pitch in 0.61f..0.62f

    fun phantomDistance(volume: Float): Double = PHANTOM_RANGE * (1.0 - volume)

    fun phantomCandidates(x: Double, z: Double, radius: Double): Set<Cell> {
        val baseX = floor(x).toInt()
        val baseZ = floor(z).toInt()
        val reach = PHANTOM_RANGE + 1
        return buildSet {
            for (dx in -reach..reach) {
                for (dz in -reach..reach) {
                    val cellX = baseX + dx
                    val cellZ = baseZ + dz
                    if (abs(hypot(cellX + 0.5 - x, cellZ + 0.5 - z) - radius) < PHANTOM_TOLERANCE) add(Cell(cellX, cellZ))
                }
            }
        }
    }

    fun narrow(previous: Set<Cell>, next: Set<Cell>): Set<Cell> {
        if (previous.isEmpty()) return next
        val both = previous.intersect(next)
        return both.ifEmpty { next }
    }

    enum class DnaColor(val rgb: Int) {
        RED(0xFF5555), GREEN(0x55FF55), BLUE(0x5555FF), YELLOW(0xFFFF55);

        companion object {
            fun of(rgb: Int?): DnaColor? = entries.firstOrNull { it.rgb == rgb }
        }
    }

    data class Swap(val column: Int, val first: Int, val second: Int)

    const val DNA_ROWS = 4
    const val DNA_COLUMNS = 9
    const val DNA_FIRST_SLOT = 9

    fun isDnaMenu(title: String): Boolean = title.endsWith(" DNA")

    fun dnaSlot(column: Int, row: Int): Int = DNA_FIRST_SLOT + row * DNA_COLUMNS + column

    fun solveDna(board: List<List<DnaColor>>, allowEnds: Boolean): List<Swap>? {
        if (board.size < 2 || board.any { it.size != DNA_ROWS || it.toSet().size != DNA_ROWS }) return null
        val first = if (allowEnds) 0 else 1
        val last = if (allowEnds) board.lastIndex else board.lastIndex - 1
        if (last < first) return null
        val count = last - first + 1
        val arranged = Array(count) { i -> permutations.map { perm -> perm.map { board[first + i][it] } } }
        val costs = Array(count) { i -> permutations.map { perm -> columnSwaps(board[first + i], perm.map { board[first + i][it] }) } }
        val best = Array(count) { IntArray(permutations.size) { UNREACHABLE } }
        val parent = Array(count) { IntArray(permutations.size) { -1 } }
        for (p in permutations.indices) {
            if (!allowEnds && !connects(board.first(), arranged[0][p])) continue
            best[0][p] = costs[0][p].size
        }
        for (i in 1 until count) {
            for (p in permutations.indices) {
                for (q in permutations.indices) {
                    if (best[i - 1][q] == UNREACHABLE || !connects(arranged[i - 1][q], arranged[i][p])) continue
                    val total = best[i - 1][q] + costs[i][p].size
                    if (total < best[i][p]) {
                        best[i][p] = total
                        parent[i][p] = q
                    }
                }
            }
        }
        var end = -1
        var cheapest = UNREACHABLE
        for (p in permutations.indices) {
            if (!allowEnds && !connects(arranged[count - 1][p], board.last())) continue
            if (best[count - 1][p] < cheapest) {
                cheapest = best[count - 1][p]
                end = p
            }
        }
        if (end < 0) return null
        val swaps = ArrayDeque<Swap>()
        var column = count - 1
        var current = end
        while (column >= 0) {
            for ((a, b) in costs[column][current].asReversed()) swaps.addFirst(Swap(first + column, a, b))
            current = parent[column][current]
            column--
        }
        return swaps.toList()
    }

    fun connects(left: List<DnaColor>, right: List<DnaColor>): Boolean = (0 until DNA_ROWS).all { row ->
        val color = left[row]
        right[row] == color || row > 0 && right[row - 1] == color || row < DNA_ROWS - 1 && right[row + 1] == color
    }

    private fun columnSwaps(from: List<DnaColor>, to: List<DnaColor>): List<Pair<Int, Int>> {
        val target = IntArray(DNA_ROWS)
        for (row in 0 until DNA_ROWS) target[from.indexOf(to[row])] = row
        val visited = BooleanArray(DNA_ROWS)
        return buildList {
            for (start in 0 until DNA_ROWS) {
                if (visited[start]) continue
                val cycle = mutableListOf<Int>()
                var row = start
                while (!visited[row]) {
                    visited[row] = true
                    cycle.add(row)
                    row = target[row]
                }
                for (k in 1 until cycle.size) add(cycle[0] to cycle[k])
            }
        }
    }

    private val permutations: List<List<Int>> = buildList {
        fun permute(prefix: List<Int>, rest: List<Int>) {
            if (rest.isEmpty()) add(prefix) else for (item in rest) permute(prefix + item, rest - item)
        }
        permute(emptyList(), (0 until DNA_ROWS).toList())
    }

    private const val UNREACHABLE = 1_000
}
