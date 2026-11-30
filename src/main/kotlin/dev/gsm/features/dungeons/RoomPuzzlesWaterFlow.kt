package dev.gsm.features.dungeons

import dev.gsm.features.dungeons.RoomPuzzleLogic.Lever

internal object WaterBoardFlow {
    data class Cell(val x: Int, val y: Int)
    data class Stream(val from: Cell, val to: Cell)

    const val FRONT_Z = 26
    private const val BACK_Z = FRONT_Z + 1
    private val columns = 6..24
    private val rows = 58..81
    private val source = Cell(15, 82)
    private const val MAX_SPREAD = 7
    private const val DROP_SEARCH = 5
    private const val WATER = "minecraft:water"

    fun block(lever: Lever): String? = when (lever) {
        Lever.COAL -> "minecraft:coal_block"
        Lever.GOLD -> "minecraft:gold_block"
        Lever.QUARTZ -> "minecraft:quartz_block"
        Lever.DIAMOND -> "minecraft:diamond_block"
        Lever.EMERALD -> "minecraft:emerald_block"
        Lever.CLAY -> "minecraft:terracotta"
        Lever.WATER -> null
    }

    fun board(blockAt: (RoomPos) -> String): Board = Board(
        rows.associateWith { y -> columns.map { x -> blockAt(RoomPos(x, y, FRONT_Z)) } },
        rows.associateWith { y -> columns.map { x -> blockAt(RoomPos(x, y, BACK_Z)) } },
    )

    class Board(private val front: Map<Int, List<String>>, private val back: Map<Int, List<String>>) {
        fun open(x: Int, y: Int, toggled: String? = null): Boolean {
            if (x !in columns || y !in rows) return false
            val shown = front.getValue(y)[x - columns.first]
            val hidden = back.getValue(y)[x - columns.first]
            val passable = RoomIdentity.isAir(shown) || shown == WATER
            return if (toggled == null) passable else passable && hidden != toggled || shown == toggled
        }

        fun streams(toggled: String? = null): List<Stream> =
            Simulation { x, y -> open(x, y, toggled) }.run()
    }

    private class Simulation(private val open: (Int, Int) -> Boolean) {
        private val streams = linkedSetOf<Stream>()
        private val falls = mutableSetOf<Cell>()

        fun run(): List<Stream> {
            fall(source)
            return streams.toList()
        }

        private fun fall(start: Cell) {
            if (!falls.add(start) || !open(start.x, start.y - 1)) return
            var y = start.y - 1
            while (open(start.x, y - 1)) y--
            val landing = Cell(start.x, y)
            streams += Stream(start, landing)
            spread(landing)
        }

        private fun spread(from: Cell) {
            val left = reach(from, -1)
            val right = reach(from, 1)
            val leftDrops = left.drops && left.steps <= DROP_SEARCH
            val rightDrops = right.drops && right.steps <= DROP_SEARCH
            when {
                leftDrops && (!right.drops || left.steps < right.steps) -> flow(from, left)
                rightDrops && (!left.drops || right.steps < left.steps) -> flow(from, right)
                else -> {
                    flow(from, left)
                    flow(from, right)
                }
            }
        }

        private fun flow(from: Cell, reach: Reach) {
            if (reach.steps == 0) return
            streams += Stream(from, reach.end)
            fall(reach.end)
        }

        private fun reach(from: Cell, direction: Int): Reach {
            var x = from.x
            var steps = 0
            while (steps < MAX_SPREAD && open(x + direction, from.y) && !open(x, from.y - 1)) {
                x += direction
                steps++
            }
            return Reach(Cell(x, from.y), steps, open(x, from.y - 1))
        }
    }

    private data class Reach(val end: Cell, val steps: Int, val drops: Boolean)
}
