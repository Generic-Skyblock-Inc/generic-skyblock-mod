package dev.gsm.features.general.navigation

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

internal class ShapedWalk(val points: List<GraphVec>, val settledPoints: Int, val resume: Resume)

internal class Resume(val cells: List<WalkCell>, val from: GraphVec? = null, val feet: Int = 0, val corner: Int = 0)

internal class WalkShaper(private val finder: WalkFinder) {
    private class Samples {
        val x = ArrayList<Double>()
        val y = ArrayList<Double>()
        val z = ArrayList<Double>()
        val low = ArrayList<Double>()
        val high = ArrayList<Double>()
        val pinned = ArrayList<Boolean>()

        val size: Int get() = x.size

        fun walk(px: Double, pz: Double, floor: Double, water: Boolean) {
            x.add(px)
            z.add(pz)
            y.add(floor + LINE_HEIGHT)
            low.add(floor + LOWEST)
            high.add(floor + if (water) HIGHEST_WATER else HIGHEST)
            pinned.add(false)
        }

        fun pin(px: Double, py: Double, pz: Double) {
            x.add(px)
            y.add(py)
            z.add(pz)
            low.add(py)
            high.add(py)
            pinned.add(true)
        }

        fun rewind(to: Int) {
            for (list in listOf(x, y, z, low, high)) while (list.size > to) list.removeAt(list.lastIndex)
            while (pinned.size > to) pinned.removeAt(pinned.lastIndex)
        }
    }

    private var traceY = 0

    fun shape(resume: Resume): ShapedWalk {
        val cells = resume.cells
        val from = resume.from
        if (cells.size == 1) return ShapedWalk(listOf(from ?: center(cells[0])), 0, resume)
        val corners = pull(cells, resume.corner)
        val samples = Samples()
        val starts = IntArray(corners.size)
        if (from == null) emitStand(samples, cells[0]) else samples.pin(from.x, from.y, from.z)
        starts[0] = 1
        val feet = IntArray(corners.size)
        feet[0] = if (from == null) cells[0].y else resume.feet
        traceY = feet[0]
        var px = samples.x[0]
        var pz = samples.z[0]
        for (c in 1 until corners.size) {
            val last = cells[corners[c - 1]]
            val to = cells[corners[c]]
            if (to.move != WalkMove.WALK && corners[c] == corners[c - 1] + 1) {
                emitSpecial(samples, last, to)
                traceY = to.y
                px = to.x + 0.5
                pz = to.z + 0.5
                starts[c] = samples.size
                feet[c] = traceY
                continue
            }
            val tx = to.x + 0.5
            val tz = to.z + 0.5
            val next = corners.getOrNull(c + 1)?.let(cells::get)?.takeIf { it.move == WalkMove.WALK || corners[c + 1] != corners[c] + 1 }
            val rounded = next != null && round(samples, px, pz, tx, tz, next.x + 0.5, next.z + 0.5, to.y)
            if (rounded) {
                px = roundedX
                pz = roundedZ
            } else {
                if (!trace(px, pz, tx, tz, samples) || traceY != to.y) stepAcross(samples, px, pz, last, to)
                traceY = to.y
                px = tx
                pz = tz
            }
            starts[c] = samples.size
            feet[c] = traceY
        }
        settleHeights(samples)
        val cut = max(0, corners.size - 3)
        val cutSample = starts[cut] - 1
        val keep = simplify(samples, cutSample)
        val points = keep.map { GraphVec(samples.x[it], samples.y[it], samples.z[it]) }
        val settled = keep.indexOf(cutSample)
        val next = Resume(
            cells.subList(corners[cut], cells.size).toList(),
            points[settled].takeIf { cut > 0 || from != null },
            feet[cut],
            if (cut > 0) corners[cut + 1] - corners[cut] else resume.corner,
        )
        return ShapedWalk(points, settled, next)
    }

    private fun center(cell: WalkCell): GraphVec =
        GraphVec(cell.x + 0.5, finder.floorAt(cell.x, cell.y, cell.z).takeUnless(Double::isNaN).let { it ?: cell.y.toDouble() } + LINE_HEIGHT, cell.z + 0.5)

    private fun emitStand(samples: Samples, cell: WalkCell) {
        val floor = finder.floorAt(cell.x, cell.y, cell.z).let { if (it.isNaN()) cell.y.toDouble() else it }
        samples.walk(cell.x + 0.5, cell.z + 0.5, floor, finder.kind(cell.x, cell.y, cell.z) == CellKind.WATER)
    }

    private fun emitSpecial(samples: Samples, from: WalkCell, to: WalkCell) {
        val a = center(from)
        val b = center(to)
        when (to.move) {
            WalkMove.LEAP -> {
                val steps = ceil(a.distance(b) / 0.4).toInt()
                val lift = 0.55
                for (i in 1..steps) {
                    val t = i.toDouble() / steps
                    samples.pin(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t + lift * 4 * t * (1 - t), a.z + (b.z - a.z) * t)
                }
            }
            WalkMove.FALL -> {
                for (i in 1..3) samples.pin(a.x + (b.x - a.x) * i / 3.0, a.y, a.z + (b.z - a.z) * i / 3.0)
                val steps = ceil(abs(a.y - b.y) / 0.5).toInt().coerceAtLeast(1)
                for (i in 1..steps) samples.pin(b.x, a.y + (b.y - a.y) * i / steps, b.z)
            }
            else -> {
                val steps = ceil(a.distance(b) / 0.5).toInt().coerceAtLeast(1)
                for (i in 1..steps) samples.pin(a.x + (b.x - a.x) * i / steps, a.y + (b.y - a.y) * i / steps, a.z + (b.z - a.z) * i / steps)
            }
        }
    }

    private fun stepAcross(samples: Samples, px: Double, pz: Double, from: WalkCell, to: WalkCell) {
        val tx = to.x + 0.5
        val tz = to.z + 0.5
        val steps = ceil(hypot(tx - px, tz - pz) / SPACING).toInt().coerceAtLeast(1)
        for (i in 1..steps) {
            val x = px + (tx - px) * i / steps
            val z = pz + (tz - pz) * i / steps
            val cell = if (floor(x).toInt() == to.x && floor(z).toInt() == to.z) to else from
            val floor = finder.floorAt(cell.x, cell.y, cell.z).let { if (it.isNaN()) cell.y.toDouble() else it }
            samples.walk(x, z, floor, finder.kind(cell.x, cell.y, cell.z) == CellKind.WATER)
        }
    }

    private fun pull(cells: List<WalkCell>, firstCorner: Int): IntArray {
        val corners = ArrayList<Int>()
        corners.add(0)
        var at = firstCorner.coerceAtMost(cells.lastIndex)
        if (at > 0) corners.add(at)
        while (at < cells.lastIndex) {
            if (cells[at + 1].move != WalkMove.WALK) {
                corners.add(++at)
                continue
            }
            var end = at + 1
            while (end < cells.lastIndex && end - at < MAX_PULL && !cells[end].mustPass && cells[end + 1].move == WalkMove.WALK) end++
            var chosen = at + 1
            var candidate = end
            while (candidate > at + 1) {
                if (straight(cells, at, candidate)) {
                    chosen = candidate
                    break
                }
                candidate -= if (candidate - at > 12) 2 else 1
            }
            corners.add(chosen)
            at = chosen
        }
        return corners.toIntArray()
    }

    private fun straight(cells: List<WalkCell>, from: Int, to: Int): Boolean {
        val a = cells[from]
        val b = cells[to]
        var pathRises = 0
        var pathWater = 0
        for (i in from + 1..to) {
            if (cells[i].y > cells[i - 1].y) pathRises++
            if (finder.kind(cells[i].x, cells[i].y, cells[i].z) == CellKind.WATER) pathWater++
        }
        maxRises = pathRises
        maxWater = pathWater * 6 + 1
        traceY = a.y
        val ok = trace(a.x + 0.5, a.z + 0.5, b.x + 0.5, b.z + 0.5, null) && traceY == b.y
        maxRises = Int.MAX_VALUE
        maxWater = Int.MAX_VALUE
        return ok
    }

    private var floors = DoubleArray(256)
    private var sides = DoubleArray(256)
    private var maxRises = Int.MAX_VALUE
    private var maxWater = Int.MAX_VALUE

    private fun trace(ax: Double, az: Double, bx: Double, bz: Double, out: Samples?): Boolean {
        val length = hypot(bx - ax, bz - az)
        val steps = ceil(length / SPACING).toInt().coerceAtLeast(1)
        var cx = floor(ax).toInt()
        var cz = floor(az).toInt()
        var cy = traceY
        var rises = 0
        var water = 0
        val mark = out?.size ?: 0
        if (floors.size <= steps) {
            floors = DoubleArray(steps * 2)
            sides = DoubleArray(steps * 2)
        }
        floors[0] = finder.floorAt(cx, cy, cz)
        sides[0] = floors[0]
        for (i in 1..steps) {
            val x = ax + (bx - ax) * i / steps
            val z = az + (bz - az) * i / steps
            val nx = floor(x).toInt()
            val nz = floor(z).toInt()
            if (nx != cx || nz != cz) {
                if (nx != cx && nz != cz && (!roomBeside(nx, cy, cz) || !roomBeside(cx, cy, nz))) return fail(out, mark)
                if (finder.edged(nx, cy, nz)) return fail(out, mark)
                val ny = finder.step(cx, cy, cz, nx, nz) ?: return fail(out, mark)
                if (finder.edged(nx, ny, nz)) return fail(out, mark)
                if (finder.floorAt(nx, ny, nz) - finder.floorAt(cx, cy, cz) > WalkFinder.STEP_HEIGHT && ++rises > maxRises) return fail(out, mark)
                cx = nx
                cz = nz
                cy = ny
            }
            floors[i] = finder.floorAt(cx, cy, cz)
            sides[i] = floors[i]
            for (corner in 0 until 4) {
                val sx = floor(x + if (corner and 1 == 0) -BODY_HALF else BODY_HALF).toInt()
                val sz = floor(z + if (corner and 2 == 0) -BODY_HALF else BODY_HALF).toInt()
                if (sx == cx && sz == cz) continue
                if (!roomBeside(sx, cy, sz)) return fail(out, mark)
                if (!finder.clear(sx, cy, sz)) sides[i] = max(sides[i], finder.floorAt(sx, cy + 1, sz))
            }
            val wet = finder.kind(cx, cy, cz) == CellKind.WATER
            if (wet && ++water > maxWater) return fail(out, mark)
            out?.walk(x, z, floors[i], wet)
        }
        for (i in 0..steps) {
            if (sides[i] - floors[i] <= WalkFinder.STEP_HEIGHT) continue
            var reach = floors[i]
            for (near in max(0, i - STEP_SAMPLES)..min(steps, i + STEP_SAMPLES)) reach = max(reach, floors[near])
            if (sides[i] - reach > WalkFinder.STEP_HEIGHT) return fail(out, mark)
        }
        traceY = cy
        return true
    }

    private fun fail(out: Samples?, mark: Int): Boolean {
        out?.rewind(mark)
        return false
    }

    private fun roomBeside(x: Int, y: Int, z: Int): Boolean {
        if (finder.edged(x, y, z)) return false
        if (finder.kind(x, y - 1, z) == CellKind.HAZARD) return false
        return finder.clear(x, y, z) || finder.standable(x, y + 1, z) && finder.kind(x, y, z) != CellKind.HAZARD
    }

    private var roundedX = 0.0
    private var roundedZ = 0.0

    private fun round(samples: Samples, px: Double, pz: Double, cx: Double, cz: Double, nx: Double, nz: Double, cornerY: Int): Boolean {
        val lenIn = hypot(cx - px, cz - pz)
        val lenOut = hypot(nx - cx, nz - cz)
        if (lenIn < 0.3 || lenOut < 0.3) return false
        val startY = traceY
        val mark = samples.size
        var cut = min(MAX_ROUNDING, min(lenIn, lenOut) * 0.48)
        while (cut >= MIN_ROUNDING) {
            val ex = cx + (nx - cx) / lenOut * cut
            val ez = cz + (nz - cz) / lenOut * cut
            traceY = cornerY
            val expected = if (trace(cx, cz, ex, ez, null)) traceY else null
            if (expected != null) {
                traceY = startY
                val ix = cx - (cx - px) / lenIn * cut
                val iz = cz - (cz - pz) / lenIn * cut
                var ok = trace(px, pz, ix, iz, samples)
                var lastX = ix
                var lastZ = iz
                val pieces = ceil(cut * 2.5).toInt().coerceIn(3, 10)
                for (i in 1..pieces) {
                    if (!ok) break
                    val t = i.toDouble() / pieces
                    val u = 1 - t
                    val qx = u * u * ix + 2 * u * t * cx + t * t * ex
                    val qz = u * u * iz + 2 * u * t * cz + t * t * ez
                    ok = trace(lastX, lastZ, qx, qz, samples)
                    lastX = qx
                    lastZ = qz
                }
                if (ok && traceY == expected) {
                    roundedX = ex
                    roundedZ = ez
                    return true
                }
                samples.rewind(mark)
            }
            cut *= 0.6
        }
        traceY = startY
        return false
    }

    private fun settleHeights(samples: Samples) {
        val n = samples.size
        val low = DoubleArray(n)
        val high = DoubleArray(n)
        for (i in 0 until n) {
            low[i] = samples.low[i]
            high[i] = samples.high[i]
            if (samples.pinned[i]) continue
            if (i > 0 && !samples.pinned[i - 1]) low[i] = max(low[i], samples.low[i - 1])
            if (i < n - 1 && !samples.pinned[i + 1]) low[i] = max(low[i], samples.low[i + 1])
            for (near in max(0, i - EDGE_SAMPLES)..min(n - 1, i + EDGE_SAMPLES)) {
                if (!samples.pinned[near] && samples.low[near] > samples.low[i] + EDGE_DROP) high[i] = max(high[i], samples.high[near])
            }
            high[i] = max(high[i], low[i] + 0.05)
        }
        val wanted = DoubleArray(n) { samples.y[it] }
        val y = DoubleArray(n) { wanted[it].coerceIn(low[it], high[it]) }
        repeat(SMOOTHING_ROUNDS) {
            for (i in 1 until n - 1) {
                if (samples.pinned[i]) continue
                y[i] = (0.08 * wanted[i] + 0.46 * (y[i - 1] + y[i + 1])).coerceIn(low[i], high[i])
            }
            for (i in n - 2 downTo 1) {
                if (samples.pinned[i]) continue
                y[i] = (0.08 * wanted[i] + 0.46 * (y[i - 1] + y[i + 1])).coerceIn(low[i], high[i])
            }
        }
        for (i in 0 until n) samples.y[i] = y[i]
    }

    private fun simplify(samples: Samples, anchor: Int): List<Int> {
        val keep = ArrayList<Int>()
        keep.add(0)
        var from = 0
        val last = samples.size - 1
        while (from < last) {
            var to = from + 1
            while (to < last && to != anchor && to - from < MAX_MERGED && fits(samples, from, to + 1)) to++
            keep.add(to)
            from = to
        }
        return keep
    }

    private fun fits(samples: Samples, from: Int, to: Int): Boolean {
        val dx = samples.x[to] - samples.x[from]
        val dy = samples.y[to] - samples.y[from]
        val dz = samples.z[to] - samples.z[from]
        val lengthSq = dx * dx + dy * dy + dz * dz
        if (lengthSq < 1e-9) return false
        for (i in from + 1 until to) {
            val ox = samples.x[i] - samples.x[from]
            val oy = samples.y[i] - samples.y[from]
            val oz = samples.z[i] - samples.z[from]
            val t = ((ox * dx + oy * dy + oz * dz) / lengthSq).coerceIn(0.0, 1.0)
            val ex = ox - dx * t
            val ey = oy - dy * t
            val ez = oz - dz * t
            if (ex * ex + ey * ey + ez * ez > MERGE_ERROR * MERGE_ERROR) return false
        }
        return true
    }

    companion object {
        const val LINE_HEIGHT = 1.0
        private const val LOWEST = 0.4
        private const val HIGHEST = 1.55
        private const val HIGHEST_WATER = 1.3
        private const val SPACING = 0.25
        private const val BODY_HALF = 0.35
        private const val MAX_PULL = 48
        private const val MAX_ROUNDING = 2.5
        private const val MIN_ROUNDING = 0.3
        private const val SMOOTHING_ROUNDS = 40
        private const val MAX_MERGED = 32
        private const val EDGE_SAMPLES = 2
        private const val STEP_SAMPLES = 4
        private const val EDGE_DROP = 0.6
        private const val MERGE_ERROR = 0.03
    }
}
