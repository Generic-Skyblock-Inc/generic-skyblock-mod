package dev.gsm.features.general.navigation

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal class WalkLine(val points: List<GraphVec>, private val gaps: Set<Int> = emptySet()) {
    val size: Int = points.size
    val arc = DoubleArray(size).also { for (i in 1 until size) it[i] = it[i - 1] + if (i - 1 in gaps) 0.0 else points[i].distance(points[i - 1]) }
    val length: Double = arc.lastOrNull() ?: 0.0

    private val gapArcs = gaps.map { arc[it] }

    fun gapAfter(index: Int): Boolean = index in gaps

    fun crossesGap(from: Double, to: Double): Boolean = gapArcs.any { from < it && to > it }

    fun segmentAt(s: Double): Int {
        var low = 0
        var high = size - 2
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (arc[mid] <= s) low = mid else high = mid - 1
        }
        return max(0, low)
    }

    fun at(s: Double): GraphVec {
        if (size == 1 || s <= 0.0) return points.first()
        if (s >= length) return points.last()
        val i = segmentAt(s)
        val span = arc[i + 1] - arc[i]
        if (span < 1e-9) return points[i + 1]
        val t = (s - arc[i]) / span
        val a = points[i]
        val b = points[i + 1]
        return GraphVec(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t)
    }

    companion object {
        const val GAP_EDGE = 1e-3
    }
}

internal class WalkRoute(
    private val probe: WalkProbe,
    private val profile: MovementProfile,
    start: GraphVec,
    private val stops: List<GraphVec>,
    private val breaks: BooleanArray,
    private val everyStop: Boolean = false,
) {
    private val finder = WalkFinder(probe, profile)
    private val shaper = WalkShaper(finder)
    private val settled = ArrayList<GraphVec>()
    private val settledGaps = HashSet<Int>()
    private var tail = Resume(emptyList())
    private var draft: List<GraphVec> = emptyList()
    private var nextStop = 0
    private var begun = false

    var origin = start

    var line = WalkLine(listOf(lineAt(start)) + stops.map(::lineAt))
        private set

    var walkedLength = 0.0
        private set

    val unwalked = ArrayList<Pair<GraphVec, GraphVec>>()

    val started: Boolean get() = begun
    val finished: Boolean get() = begun && nextStop >= stops.size

    fun prepare(length: Double, maxNanos: Long = Long.MAX_VALUE) {
        val start = System.nanoTime()
        while (!finished && walkedLength < length && System.nanoTime() - start < maxNanos) if (!extend()) return
    }

    fun extend(): Boolean {
        if (finished || stops.isEmpty()) return false
        finder.startSearch(SEARCH_BUDGET)
        if (!begun) {
            val cell = snap(origin) ?: return false
            tail = Resume(listOf(cell))
            begun = true
        }
        val cells = ArrayList(tail.cells)
        var goal = nextStop
        var added = 0
        while (goal < stops.size && added < PIECE_CELLS) {
            if (!loaded(stops[goal])) break
            val leg = nextLeg(cells.last(), goal)
            if (leg == null) {
                if (added > 0) break
                return jumpTo(goal, breakBefore(goal))
            }
            for (i in 1 until leg.cells.size) append(cells, leg.cells[i], tail.corner)
            added += leg.cells.size
            goal = leg.goal + 1
        }
        if (goal == nextStop) return false
        nextStop = goal
        val shaped = shaper.shape(Resume(cells, tail.from, tail.feet, tail.corner))
        if (finished) {
            draft = shaped.points
        } else {
            for (i in 0 until shaped.settledPoints) settled.add(shaped.points[i])
            draft = shaped.points.subList(shaped.settledPoints, shaped.points.size)
        }
        tail = shaped.resume
        rebuild()
        return true
    }

    private class Leg(val cells: List<WalkCell>, val goal: Int)

    private fun nextLeg(from: WalkCell, goal: Int): Leg? {
        if (everyStop) {
            val to = snap(stops[goal]) ?: return null
            val apart = distance(from, stops[goal])
            if (apart > MAX_LEG) return null
            val found = finder.find(from, to, STOP_EXPANDED) ?: return null
            if (goal > 0 && found.size > 2 * apart + 8) return null
            return Leg(found.dropLast(1) + found.last().copy(mustPass = true), goal)
        }
        if (breakBefore(goal)) {
            val found = connect(from, goal) ?: return null
            return Leg(found, goal).takeIf { found.size <= 1.6 * distance(from, stops[goal]) + 6 }
        }
        val far = skipClose(from, goal)
        if (far == goal && goal == stops.lastIndex - 1 && !breakBefore(goal + 1) && distance(from, stops[goal + 1]) < distance(from, stops[goal]) + 8) {
            val found = connect(from, goal + 1)
            if (found != null && found.size <= 1.4 * distance(from, stops[goal + 1]) + 4) return Leg(found, goal + 1)
        }
        for (candidate in intArrayOf(far, goal, goal + 1, goal + 2).distinct()) {
            if (candidate > stops.lastIndex || (goal + 1..candidate).any(::breakBefore) || !loaded(stops[candidate])) continue
            connect(from, candidate)?.let { return Leg(it, candidate) }
        }
        return null
    }

    private fun breakBefore(stop: Int): Boolean = stop > 0 && breaks.getOrElse(stop - 1) { false }

    private fun skipClose(from: WalkCell, goal: Int): Int {
        var at = goal
        while (at < stops.lastIndex && !breakBefore(at + 1) && (at + 1 == stops.lastIndex || !breakBefore(at + 2)) &&
            distance(from, stops[at + 1]) < SKIP_DISTANCE && loaded(stops[at + 1])
        ) at++
        return at
    }

    private fun connect(from: WalkCell, goal: Int): List<WalkCell>? {
        val stop = stops[goal]
        val last = goal == stops.lastIndex
        val to = snap(stop) ?: if (last) cellOf(stop) else return null
        val exact = !last && breakBefore(goal + 1)
        if (distance(from, stop) > MAX_LEG) return null
        return finder.find(from, to, nearEnough = !exact)
    }

    private fun append(cells: ArrayList<WalkCell>, cell: WalkCell, fixed: Int) {
        val from = max(fixed, cells.size - LOOP_WINDOW)
        for (i in cells.lastIndex downTo from) {
            val seen = cells[i]
            if (seen.mustPass) break
            if (seen.x == cell.x && seen.y == cell.y && seen.z == cell.z) {
                while (cells.size > i + 1) cells.removeAt(cells.lastIndex)
                return
            }
        }
        cells.add(cell)
    }

    private fun jumpTo(goal: Int, teleport: Boolean): Boolean {
        val stop = stops[goal]
        if (!teleport) unwalked.add(center(tail.cells.last()) to stop)
        settled.addAll(draft.ifEmpty { listOf(center(tail.cells.last())) })
        draft = emptyList()
        if (teleport) settledGaps.add(settled.lastIndex)
        val landing = snap(stop)
        nextStop = goal + 1
        tail = Resume(listOf(landing ?: cellOf(stop)))
        if (landing == null) settled.add(lineAt(stop))
        draft = listOf(landing?.let(::center) ?: lineAt(stop))
        rebuild()
        return true
    }

    private fun rebuild() {
        val points = ArrayList<GraphVec>(settled.size + draft.size + stops.size - nextStop)
        val gaps = HashSet(settledGaps)
        points.addAll(settled)
        points.addAll(draft)
        val known = points.size
        for (i in nextStop until stops.size) {
            if (breakBefore(i) && stops[i].distance(stops[i - 1]) > IslandGraph.TELEPORT_EDGE_DIST) gaps.add(points.lastIndex)
            points.add(lineAt(stops[i]))
        }
        line = WalkLine(points, gaps)
        walkedLength = if (nextStop >= stops.size) line.length else line.arc[max(0, known - 1)]
    }

    fun rejoin(player: GraphVec, progress: Double): Boolean {
        if (!begun) return false
        finder.startSearch(SEARCH_BUDGET)
        val from = snap(player) ?: return false
        val solidLength = if (settled.isEmpty()) 0.0 else line.arc[settled.lastIndex]
        val limit = if (finished) line.length else solidLength
        var best: List<WalkCell>? = null
        var bestCost = Double.MAX_VALUE
        var bestAt = 0.0
        for (ahead in REJOIN_AHEAD) {
            val s = min(progress + ahead, limit)
            if (s < progress) break
            val point = line.at(s)
            val to = snap(GraphVec(floor(point.x), floor(point.y - WalkShaper.LINE_HEIGHT + 0.05) + 1, floor(point.z))) ?: continue
            if (distance(from, GraphVec(to.x.toDouble(), to.y + 1.0, to.z.toDouble())) > MAX_LEG) continue
            val found = finder.find(from, to, REJOIN_EXPANDED) ?: continue
            val cost = found.size - s
            if (cost < bestCost - 1.0) {
                best = found
                bestCost = cost
                bestAt = s
            }
            if (s >= limit) break
        }
        val cells = best ?: return false
        val joined = ArrayList(shaper.shape(Resume(cells)).points)
        val all = line.points
        var index = if (bestAt >= line.length) all.size else line.segmentAt(bestAt) + 1
        while (index < all.size && line.arc[index] < bestAt + 0.4) index++
        val oldSettled = settled.size
        val gaps = settledGaps.filter { it >= index }.map { it - index + joined.size }
        if (finished) {
            joined.addAll(all.subList(min(index, all.size), all.size))
            draft = emptyList()
        } else if (index < oldSettled) {
            joined.addAll(settled.subList(index, oldSettled))
        }
        settled.clear()
        settled.addAll(joined)
        settledGaps.clear()
        settledGaps.addAll(gaps)
        rebuild()
        return true
    }

    private fun loaded(at: GraphVec): Boolean =
        probe.cell(floor(at.x).toInt(), floor(at.y).toInt(), floor(at.z).toInt()) != CellKind.UNLOADED

    private fun snap(at: GraphVec): WalkCell? = finder.snap(floor(at.x).toInt(), floor(at.y).toInt(), floor(at.z).toInt())

    private fun cellOf(at: GraphVec) = WalkCell(floor(at.x).toInt(), floor(at.y).toInt() - 1, floor(at.z).toInt())

    private fun center(cell: WalkCell): GraphVec {
        val floor = finder.floorAt(cell.x, cell.y, cell.z).let { if (it.isNaN()) cell.y.toDouble() else it }
        return GraphVec(cell.x + 0.5, floor + WalkShaper.LINE_HEIGHT, cell.z + 0.5)
    }

    private fun distance(from: WalkCell, to: GraphVec): Double = GraphVec(from.x.toDouble(), from.y + 1.0, from.z.toDouble()).distance(to)

    companion object {
        private const val SEARCH_BUDGET = 7_000
        private const val PIECE_CELLS = 32
        private const val SKIP_DISTANCE = 14.0
        private const val MAX_LEG = 60.0
        private const val LOOP_WINDOW = 80
        private const val REJOIN_EXPANDED = 2_500
        private const val STOP_EXPANDED = 3_000
        private val REJOIN_AHEAD = doubleArrayOf(2.0, 6.0, 12.0, 20.0)

        fun lineAt(stop: GraphVec): GraphVec = GraphVec(floor(stop.x) + 0.5, stop.y - 1.0 + WalkShaper.LINE_HEIGHT, floor(stop.z) + 0.5)
    }
}
