package dev.gsm.features.general.navigation

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

internal class WalkTrail(line: WalkLine, private val staysNear: Boolean = false) {
    var line = line
        private set
    var progress = 0.0
        private set
    var nearLength = NEAR_LENGTHS.first()
        private set
    var blocked = false
        private set

    private var wantedLength = nearLength
    private var clearChecks = 0
    private var offsetX = 0.0
    private var offsetY = 0.0
    private var offsetZ = 0.0
    private var lastFrame = Long.MIN_VALUE
    private var before: Array<GraphVec>? = null
    private var shifts: Array<GraphVec>? = null
    private var shiftStart = 0L

    val remaining: Double get() = line.length - progress + hypot(offsetX, offsetZ)

    val strayed: Double get() = max(hypot(offsetX, offsetZ), abs(offsetY))

    fun show(next: WalkLine, keepProgress: Boolean) {
        if (next === line) return
        if (lastFrame != Long.MIN_VALUE) before = Array(SHIFT_SAMPLES) { place(it * SHIFT_SPACING, lastFrame) }
        line = next
        shifts = null
        if (!keepProgress) progress = 0.0
        progress = min(progress, line.length)
    }

    fun follow(anchor: GraphVec, steadyHeight: Boolean, now: Long) {
        val first = lastFrame == Long.MIN_VALUE
        val seconds = if (first) 0.0 else ((now - lastFrame) / 1e9).coerceIn(0.0, 0.25)
        val nearest = project(anchor)
        if (!first && abs(nearest - progress) > JUMP_DISTANCE && before == null) {
            before = Array(SHIFT_SAMPLES) { place(it * SHIFT_SPACING, lastFrame) }
            shifts = null
            progress = nearest
        } else {
            val behind = nearest - progress
            progress = if (first || abs(behind) > JUMP_DISTANCE) nearest else progress + behind * (1 - exp(-seconds / (PROGRESS_EASE + LONG_EASE * abs(behind))))
        }
        val at = line.at(progress)
        offsetX = anchor.x - at.x
        offsetZ = anchor.z - at.z
        val dy = anchor.y - at.y
        offsetY = if (steadyHeight) sign(dy) * max(0.0, abs(dy) - HEIGHT_SLACK) else dy
        nearLength = if (first) wantedLength else nearLength + (wantedLength - nearLength) * (1 - exp(-seconds / LENGTH_EASE))
        lastFrame = now
        val old = before
        if (old != null) {
            shifts = shiftsFrom(old)
            shiftStart = now
            before = null
        }
    }

    fun check(probe: WalkProbe) {
        val shortest = 1.3 * strayed
        var best = 0.0
        for (length in NEAR_LENGTHS) {
            if (length < shortest && length != NEAR_LENGTHS.first()) break
            if (isClear(probe, length)) {
                best = length
                break
            }
        }
        blocked = best == 0.0
        if (blocked) {
            wantedLength = max(NEAR_LENGTHS.last(), shortest)
            clearChecks = 0
        } else if (best < wantedLength) {
            wantedLength = best
            clearChecks = 0
        } else if (best > wantedLength && ++clearChecks >= GROW_CHECKS) {
            wantedLength = best
            clearChecks = 0
        }
    }

    private fun isClear(probe: WalkProbe, length: Double): Boolean {
        val steps = (length / CHECK_SPACING).toInt() + 1
        var last = blend(0.0, length)
        for (i in 1..steps) {
            val next = blend(length * i / steps, length)
            if (!probe.canSee(last, next)) return false
            last = next
        }
        return true
    }

    private fun shiftsFrom(old: Array<GraphVec>): Array<GraphVec> {
        var segment = 0
        var keep = 1.0
        return Array(SHIFT_SAMPLES) { index ->
            val target = settled(index * SHIFT_SPACING)
            var nearest = old[segment]
            var nearestSq = Double.MAX_VALUE
            for (i in segment until min(old.lastIndex, segment + SHIFT_WINDOW)) {
                val point = target.nearestPointOnLine(old[i], old[i + 1])
                val distanceSq = point.distanceSq(target)
                if (distanceSq < nearestSq - 1e-9) {
                    nearestSq = distanceSq
                    nearest = point
                    segment = i
                }
            }
            if (nearestSq > SHIFT_LIMIT * SHIFT_LIMIT || index > SHIFT_SAMPLES - SHIFT_FADE) keep = max(0.0, keep - 1.0 / SHIFT_FADE)
            (nearest - target) * keep
        }
    }

    fun place(d: Double, now: Long = lastFrame): GraphVec {
        val rest = settled(d)
        val moving = shifts ?: return rest
        val t = (now - shiftStart) / SHIFT_NANOS
        if (t >= 1.0) {
            shifts = null
            return rest
        }
        val slot = d / SHIFT_SPACING
        val index = slot.toInt()
        if (index >= moving.lastIndex) return rest
        val a = moving[index]
        val b = moving[index + 1]
        val u = slot - index
        val fade = 1 - smooth(t)
        return rest + (a * (1 - u) + b * u) * fade
    }

    private fun settled(d: Double) = blend(d, nearLength)

    private fun blend(d: Double, length: Double): GraphVec {
        val at = line.at(progress + d)
        if (d >= length) return at
        val fade = 1 - smooth(d / length)
        return GraphVec(at.x + offsetX * fade, at.y + offsetY * fade, at.z + offsetZ * fade)
    }

    fun distances(limit: Double, splits: List<Double> = emptyList()): DoubleArray {
        val end = min(limit, line.length - progress)
        val out = ArrayList<Double>()
        val fine = min(end, if (shifts != null) SHIFT_SAMPLES * SHIFT_SPACING else nearLength)
        val pieces = (fine / DRAW_SPACING).toInt()
        for (i in 0..pieces) out.add(i * DRAW_SPACING)
        var vertex = line.segmentAt(progress) + 1
        while (vertex < line.size && line.arc[vertex] - progress <= end) {
            val edge = when {
                line.gapAfter(vertex) -> -WalkLine.GAP_EDGE
                line.gapAfter(vertex - 1) -> WalkLine.GAP_EDGE
                else -> 0.0
            }
            out.add(max(0.0, line.arc[vertex] - progress + edge))
            vertex++
        }
        for (split in splits) if (split > progress && split - progress < end) out.add(split - progress)
        out.add(max(0.0, end))
        out.sort()
        return out.toDoubleArray()
    }

    private fun project(anchor: GraphVec): Double {
        val local = nearest(anchor, max(0.0, progress - LOOK_BACK), progress + LOOK_FORWARD)
        val localDistance = line.at(local).distance(anchor)
        if (staysNear || localDistance < SEARCH_DISTANCE) return local
        val anywhere = nearest(anchor, 0.0, line.length)
        return if (line.at(anywhere).distance(anchor) < localDistance - SWITCH_MARGIN) anywhere else local
    }

    private fun nearest(anchor: GraphVec, from: Double, to: Double): Double {
        var best = from.coerceAtMost(line.length)
        var bestSq = Double.MAX_VALUE
        var i = line.segmentAt(from)
        while (i < line.size - 1 && line.arc[i] <= to) {
            if (!line.gapAfter(i)) {
                val a = line.points[i]
                val b = line.points[i + 1]
                val dx = b.x - a.x
                val dy = b.y - a.y
                val dz = b.z - a.z
                val span = dx * dx + dy * dy + dz * dz
                val raw = if (span < 1e-12) 0.0 else ((anchor.x - a.x) * dx + (anchor.y - a.y) * dy + (anchor.z - a.z) * dz) / span
                val length = line.arc[i + 1] - line.arc[i]
                val low = if (length > 0) ((from - line.arc[i]) / length).coerceIn(0.0, 1.0) else 0.0
                val high = if (length > 0) ((to - line.arc[i]) / length).coerceIn(low, 1.0) else low
                val t = raw.coerceIn(low, high)
                val ox = anchor.x - a.x - dx * t
                val oy = anchor.y - a.y - dy * t
                val oz = anchor.z - a.z - dz * t
                val distanceSq = ox * ox + oy * oy + oz * oz
                if (distanceSq < bestSq) {
                    bestSq = distanceSq
                    best = line.arc[i] + length * t
                }
            }
            i++
        }
        return best
    }

    private companion object {
        val NEAR_LENGTHS = doubleArrayOf(10.0, 7.0, 5.0, 3.5, 2.5, 1.5)
        const val PROGRESS_EASE = 0.06
        const val LONG_EASE = 0.05
        const val LENGTH_EASE = 0.12
        const val HEIGHT_SLACK = 1.3
        const val JUMP_DISTANCE = 6.0
        const val LOOK_BACK = 4.0
        const val LOOK_FORWARD = 6.0
        const val SEARCH_DISTANCE = 2.0
        const val SWITCH_MARGIN = 1.5
        const val CHECK_SPACING = 0.75
        const val GROW_CHECKS = 3
        const val DRAW_SPACING = 0.5
        const val SHIFT_SPACING = 0.5
        const val SHIFT_SAMPLES = 57
        const val SHIFT_FADE = 10
        const val SHIFT_WINDOW = 12
        const val SHIFT_LIMIT = 9.0
        const val SHIFT_NANOS = 300_000_000.0

        fun smooth(t: Double): Double = t.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
    }
}
