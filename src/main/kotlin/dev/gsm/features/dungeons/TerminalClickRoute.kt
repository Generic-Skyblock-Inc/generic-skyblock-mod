package dev.gsm.features.dungeons

import kotlin.math.hypot
import kotlin.math.log2

internal object TerminalClickRoute {
    const val EXACT_LIMIT = 16
    private const val CHEST_WIDTH = 9
    private const val SLOT_COUNT = 54
    private const val MIN_GAIN = 1e-4f

    private val moveCost = Array(SLOT_COUNT) { from ->
        FloatArray(SLOT_COUNT) { to ->
            val columns = (from % CHEST_WIDTH - to % CHEST_WIDTH).toDouble()
            val rows = (from / CHEST_WIDTH - to / CHEST_WIDTH).toDouble()
            log2(1.0 + hypot(columns, rows)).toFloat()
        }
    }

    fun cost(from: Int, to: Int): Float = moveCost[from][to]

    fun plan(targets: Collection<Int>, from: Int?): List<Int> {
        val distinct = targets.filter { it in 0 until SLOT_COUNT }.distinct()
        val start = from?.takeIf { it in 0 until SLOT_COUNT }
        val stops = distinct.filter { it != start }
        val head = listOfNotNull(start?.takeIf { it in distinct })
        val order = when {
            stops.size <= 1 -> stops
            stops.size <= EXACT_LIMIT -> shortest(stops, start)
            else -> untangle(nearestFirst(stops, start), start)
        }
        return head + order
    }

    fun length(route: List<Int>, from: Int?): Float {
        var total = 0f
        var at = from
        for (stop in route) {
            if (at != null) total += moveCost[at][stop]
            at = stop
        }
        return total
    }

    private fun shortest(stops: List<Int>, start: Int?): List<Int> {
        val count = stops.size
        val all = (1 shl count) - 1
        val best = FloatArray((all + 1) * count) { Float.MAX_VALUE }
        val previous = ByteArray((all + 1) * count)
        for (stop in 0 until count) {
            best[(1 shl stop) * count + stop] = if (start == null) 0f else moveCost[start][stops[stop]]
        }
        for (visited in 1..all) {
            var lastBits = visited
            while (lastBits != 0) {
                val last = lastBits.countTrailingZeroBits()
                lastBits = lastBits and (lastBits - 1)
                val reached = best[visited * count + last]
                if (reached == Float.MAX_VALUE) continue
                val costs = moveCost[stops[last]]
                var nextBits = all and visited.inv()
                while (nextBits != 0) {
                    val next = nextBits.countTrailingZeroBits()
                    nextBits = nextBits and (nextBits - 1)
                    val state = (visited or (1 shl next)) * count + next
                    val total = reached + costs[stops[next]]
                    if (total < best[state]) {
                        best[state] = total
                        previous[state] = last.toByte()
                    }
                }
            }
        }
        var last = (0 until count).minBy { best[all * count + it] }
        var visited = all
        val order = IntArray(count)
        for (position in count - 1 downTo 0) {
            order[position] = stops[last]
            val before = previous[visited * count + last].toInt()
            visited = visited and (1 shl last).inv()
            last = before
        }
        return order.asList()
    }

    private fun nearestFirst(stops: List<Int>, start: Int?): IntArray {
        val left = stops.toMutableList()
        var at = start ?: left.minBy { candidate -> left.sumOf { moveCost[candidate][it].toDouble() } }
        return IntArray(stops.size) {
            val next = left.minBy { moveCost[at][it] }
            left.remove(next)
            at = next
            next
        }
    }

    private fun untangle(order: IntArray, start: Int?): List<Int> {
        fun edge(from: Int?, to: Int?): Float = if (from == null || to == null) 0f else moveCost[from][to]
        var improved = true
        while (improved) {
            improved = false
            for (first in 0 until order.size - 1) {
                for (last in first + 1 until order.size) {
                    val before = if (first == 0) start else order[first - 1]
                    val after = order.getOrNull(last + 1)
                    val gain = edge(before, order[first]) + edge(order[last], after) -
                        edge(before, order[last]) - edge(order[first], after)
                    if (gain > MIN_GAIN) {
                        order.reverse(first, last + 1)
                        improved = true
                    }
                }
            }
        }
        return order.asList()
    }
}

internal class TerminalRoute {
    private var targets = emptySet<Int>()
    private var from: Int? = null

    var order = emptyList<Int>()
        private set

    fun update(remaining: Collection<Int>, lastClicked: Int?): List<Int> {
        val next = remaining.toSet()
        if (next == targets && lastClicked == from) return order
        val head = order.firstOrNull()
        val followed = head != null && lastClicked == head && (next == targets || next == targets - head)
        order = when {
            !followed -> TerminalClickRoute.plan(next, lastClicked)
            next == targets -> order
            else -> order.drop(1)
        }
        targets = next
        from = lastClicked
        return order
    }
}
