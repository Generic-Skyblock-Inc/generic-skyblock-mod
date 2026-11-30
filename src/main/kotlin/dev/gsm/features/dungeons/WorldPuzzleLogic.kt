package dev.gsm.features.dungeons

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal object WorldPuzzleLogic {
    enum class BlazeOrder { HIGHER, LOWER }

    data class IceCell(val x: Int, val z: Int) {
        operator fun plus(other: IceCell) = IceCell(x + other.x, z + other.z)
    }

    data class IceArena(val grid: Set<IceCell>, val exit: Set<IceCell>)

    private val blazeTag = Regex("""^\[Lv\s*\d+]\s+.*?\bBlaze\s+[^/]+/(.+)❤$""")
    private val winningLines = arrayOf(
        intArrayOf(0, 1, 2), intArrayOf(3, 4, 5), intArrayOf(6, 7, 8),
        intArrayOf(0, 3, 6), intArrayOf(1, 4, 7), intArrayOf(2, 5, 8),
        intArrayOf(0, 4, 8), intArrayOf(2, 4, 6),
    )
    private val steps = listOf(IceCell(0, -1), IceCell(1, 0), IceCell(0, 1), IceCell(-1, 0))
    const val EMPTY = ' '
    const val X = 'X'
    const val O = 'O'

    fun parseBlazeMaxHealth(name: String): Long? {
        val tag = stripFormatting(name).trim()
        if (!blazeTag.matches(tag)) return null
        return SkyBlockNumbers.parseGroupedLong(tag.substringAfterLast('/').dropLast(1))?.takeIf { it > 0 }
    }

    fun detectBlazeOrder(chestY: Double, lowestBlazeY: Double, highestBlazeY: Double): BlazeOrder? = when {
        chestY < lowestBlazeY -> BlazeOrder.HIGHER
        chestY > highestBlazeY -> BlazeOrder.LOWER
        else -> null
    }

    fun <T> sortBlazes(blazes: List<T>, order: BlazeOrder, maxHealth: (T) -> Long): List<T> =
        when (order) {
            BlazeOrder.HIGHER -> blazes.sortedBy(maxHealth)
            BlazeOrder.LOWER -> blazes.sortedByDescending(maxHealth)
        }

    fun ticTacToeMark(centerColor: Byte): Char? = when (centerColor.toInt() and 0xFF) {
        114 -> X
        33 -> O
        else -> null
    }

    fun ticTacToeClickBlocked(marks: String, solution: List<Int>, clicked: Int): Boolean =
        solution.isNotEmpty() && marks.getOrNull(clicked) == EMPTY && clicked !in solution

    class BlazeCompletion<Room> {
        private var room: Room? = null
        private var lastAlive = 0
        private var announced = false

        fun observe(blazeRoom: Room?, alive: Int, playerRoom: Room): Boolean {
            if (blazeRoom != null) {
                if (blazeRoom != room) announced = false
                room = blazeRoom
                lastAlive = alive
                return false
            }
            val done = !announced && lastAlive == 1 && room == playerRoom
            if (done) announced = true
            lastAlive = 0
            return done
        }

        fun clear() {
            room = null
            lastAlive = 0
            announced = false
        }
    }

    fun solveTicTacToe(board: CharArray, player: Char = O): List<Int> {
        if (board.size != 9 || (player != X && player != O) || board.any { it != X && it != O && it != EMPTY }) {
            return emptyList()
        }
        if (wins(board, X) || wins(board, O)) return emptyList()
        val position = board.copyOf()
        val opponent = otherMark(player)
        val bestMoves = mutableListOf<Int>()
        var best = Int.MIN_VALUE
        for (index in position.indices) {
            if (position[index] != EMPTY) continue
            position[index] = player
            val score = -scoreMoves(position, opponent, 1, -10, 10)
            position[index] = EMPTY
            if (score > best) {
                best = score
                bestMoves.clear()
            }
            if (score == best) bestMoves.add(index)
        }
        return bestMoves
    }

    private fun scoreMoves(board: CharArray, player: Char, depth: Int, lowerBound: Int, upperBound: Int): Int {
        val opponent = otherMark(player)
        if (wins(board, opponent)) return depth - 10
        if (EMPTY !in board) return 0
        var alpha = lowerBound
        var best = Int.MIN_VALUE
        for (index in board.indices) {
            if (board[index] != EMPTY) continue
            board[index] = player
            val score = -scoreMoves(board, opponent, depth + 1, -upperBound, -alpha)
            board[index] = EMPTY
            best = maxOf(score, best)
            alpha = maxOf(alpha, score)
            if (alpha >= upperBound) break
        }
        return best
    }

    private fun wins(board: CharArray, mark: Char): Boolean =
        winningLines.any { (first, second, third) -> board[first] == mark && board[second] == mark && board[third] == mark }

    private fun otherMark(player: Char): Char = if (player == X) O else X

    fun readIceArena(isOpen: (IceCell) -> Boolean): IceArena {
        val grid = buildSet {
            for (z in 8..28) {
                val columns = if (z <= 24) 7..23 else 14..16
                for (x in columns) {
                    val cell = IceCell(x, z)
                    if (isOpen(cell)) add(cell)
                }
            }
        }
        return IceArena(grid, grid.filterTo(mutableSetOf()) { it.z >= 25 })
    }

    fun solveIcePath(grid: Set<IceCell>, start: IceCell, goal: IceCell): List<IceCell> =
        solveIcePath(grid, start, setOf(goal))

    fun solveIcePath(grid: Set<IceCell>, start: IceCell, goals: Set<IceCell>): List<IceCell> {
        if (start !in grid || goals.none { it in grid }) return emptyList()
        val previous = mutableMapOf<IceCell, IceCell?>(start to null)
        val pending = ArrayDeque<IceCell>()
        pending.add(start)
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            if (current in goals) return generateSequence(current) { previous[it] }.toList().asReversed()
            for (step in steps) {
                var end = current
                while (end + step in grid) end += step
                if (end in previous) continue
                previous[end] = current
                pending.add(end)
            }
        }
        return emptyList()
    }
}
