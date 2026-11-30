package dev.gsm.features.mining

import dev.gsm.util.stripFormatting
import kotlin.math.abs

internal object FossilSolverLogic {
    const val WIDTH = 9
    const val HEIGHT = 6
    const val SIZE = WIDTH * HEIGHT

    enum class Tile { UNKNOWN, EMPTY, FOSSIL }

    internal enum class Orientation(val quarterTurns: Int, val flipped: Boolean) {
        R0(0, false), R90(1, false), R180(2, false), R270(3, false),
        F0(0, true), F90(1, true), F180(2, true), F270(3, true),
    }

    enum class Fossil(val label: String, rows: List<String>, orientations: List<Orientation>) {
        CLAW("Claw", listOf(
            ".#....",
            "####..",
            ".##.#.",
            ".#.#.#",
            "..#.#.",
        ), listOf(Orientation.R0, Orientation.R180, Orientation.F90, Orientation.F180)),
        TUSK("Tusk", listOf(
            "....#",
            ".#..#",
            "#...#",
            ".#.#.",
            "..#..",
        ), listOf(Orientation.R0, Orientation.R90, Orientation.R180, Orientation.F270)),
        UGLY("Ugly", listOf(
            "..##..",
            ".####.",
            "######",
            ".####.",
        ), listOf(Orientation.R0, Orientation.R90, Orientation.R180, Orientation.R270)),
        HELIX("Helix", listOf(
            "#####",
            "#...#",
            "#.#.#",
            "#.###",
        ), listOf(Orientation.R0, Orientation.R90, Orientation.R180, Orientation.F270)),
        WEBBED("Webbed", listOf(
            "...#...",
            "#..#..#",
            ".#.#.#.",
            "..###..",
        ), listOf(Orientation.R0, Orientation.F0)),
        FOOTPRINT("Footprint", listOf(
            "#.#.#",
            "#.#.#",
            ".###.",
            ".###.",
            "..#..",
        ), listOf(Orientation.R0, Orientation.R90, Orientation.R180, Orientation.R270)),
        CLUBBED("Clubbed", listOf(
            "......##",
            ".#....##",
            "#....#..",
            ".####...",
        ), listOf(Orientation.R0, Orientation.R180, Orientation.F0, Orientation.F180)),
        SPINE("Spine", listOf(
            "..##..",
            ".####.",
            "######",
        ), listOf(Orientation.R0, Orientation.R90, Orientation.R180, Orientation.R270));

        internal val shape = Shape.parse(rows)
        internal val shapes = orientations.map { shape.oriented(it) }.distinct()
        val tileCount get() = shape.cells.size
    }

    internal data class Shape(val width: Int, val height: Int, val cells: Set<Pair<Int, Int>>) {
        fun oriented(orientation: Orientation): Shape {
            var result = if (orientation.flipped) flipped() else this
            repeat(orientation.quarterTurns) { result = result.rotated() }
            return result
        }

        private fun flipped() = Shape(width, height, cells.mapTo(HashSet()) { (x, y) -> x to height - 1 - y })

        private fun rotated() = Shape(height, width, cells.mapTo(HashSet()) { (x, y) -> height - 1 - y to x })

        companion object {
            fun parse(rows: List<String>): Shape {
                val width = rows.first().length
                require(rows.all { it.length == width })
                val cells = buildSet {
                    rows.forEachIndexed { y, row -> row.forEachIndexed { x, char -> if (char == '#') add(x to y) } }
                }
                return Shape(width, rows.size, cells)
            }
        }
    }

    data class Placement(val fossil: Fossil, val slots: Set<Int>)

    val placements: List<Placement> = Fossil.entries.flatMap { fossil ->
        fossil.shapes.flatMap { shape ->
            (0..WIDTH - shape.width).flatMap { offsetX ->
                (0..HEIGHT - shape.height).map { offsetY ->
                    Placement(fossil, shape.cells.mapTo(HashSet()) { (x, y) -> (y + offsetY) * WIDTH + x + offsetX })
                }
            }
        }
    }.distinct()

    data class Solution(
        val chances: List<Double>,
        val best: Set<Int>,
        val patterns: Int,
        val minimumClicks: Int?,
        val fossil: Fossil?,
    ) {
        val complete: Boolean get() = minimumClicks == 0
    }

    fun solve(board: List<Tile>, progressPercent: Double?): Solution {
        require(board.size == SIZE)
        val fossils = board.indices.filterTo(HashSet()) { board[it] == Tile.FOSSIL }
        val empty = board.indices.filterTo(HashSet()) { board[it] == Tile.EMPTY }
        val valid = placements.filter { placement ->
            placement.slots.containsAll(fossils) && placement.slots.none(empty::contains) &&
                matchesProgress(placement.fossil, fossils.size, progressPercent)
        }
        val chances = board.indices.map { index ->
            if (board[index] != Tile.UNKNOWN || valid.isEmpty()) 0.0
            else valid.count { index in it.slots }.toDouble() / valid.size
        }
        val top = chances.max()
        return Solution(
            chances = chances,
            best = if (top > 0) chances.indices.filterTo(HashSet()) { chances[it] == top } else emptySet(),
            patterns = valid.size,
            minimumClicks = valid.minOfOrNull { it.fossil.tileCount - fossils.size },
            fossil = valid.map(Placement::fossil).distinct().singleOrNull(),
        )
    }

    private fun matchesProgress(fossil: Fossil, uncovered: Int, progressPercent: Double?): Boolean {
        if (progressPercent == null || uncovered == 0) return true
        return abs(uncovered * 100.0 / fossil.tileCount - progressPercent) <= PROGRESS_TOLERANCE
    }

    private val progress = Regex("""Fossil Excavation Progress: (\d+(?:\.\d+)?)%""")
    private val charges = Regex("""Chisel Charges Remaining: (\d+)""")

    fun tile(itemName: String): Tile = when (stripFormatting(itemName).trim()) {
        "Dirt" -> Tile.UNKNOWN
        "Fossil" -> Tile.FOSSIL
        else -> Tile.EMPTY
    }

    fun progressPercent(lore: List<String>): Double? =
        lore.firstNotNullOfOrNull { progress.find(stripFormatting(it))?.groupValues?.get(1)?.toDoubleOrNull() }

    fun chiselCharges(lore: List<String>): Int? =
        lore.firstNotNullOfOrNull { charges.find(stripFormatting(it))?.groupValues?.get(1)?.toIntOrNull() }

    fun isStartMenu(itemNames: List<String>): Boolean = itemNames.any { stripFormatting(it).trim() == "Start Excavator" }

    class ExcavatorProfit {
        private val reader = MiningLoot.Reader(excavationComplete)
        val loot = MiningLoot.Ledger()
        var excavations = 0L
            private set

        fun chat(raw: String) {
            if (stripFormatting(raw).trim() == NOTHING_FOUND) excavations++
            for (block in reader.read(raw)) {
                excavations++
                loot.add(block.drops)
            }
        }

        fun scrapCost(price: (String) -> Double?): Double = excavations * (price(SUSPICIOUS_SCRAP) ?: 0.0)

        fun leaveWorld() = reader.clear()

        fun reset() {
            reader.clear()
            loot.clear()
            excavations = 0
        }
    }

    private val excavationComplete = Regex("""EXCAVATION COMPLETE""")
    private const val NOTHING_FOUND = "You didn't find anything. Maybe next time!"
    private const val SUSPICIOUS_SCRAP = "SUSPICIOUS_SCRAP"
    const val FOSSIL_DUST = "Fossil Dust"
    const val SCREEN_TITLE = "Fossil Excavator"
    private const val PROGRESS_TOLERANCE = 0.06
}
