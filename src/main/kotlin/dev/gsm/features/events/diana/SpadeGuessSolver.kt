package dev.gsm.features.events.diana

import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal class SpadeGuessSolver(private val canHold: (BlockPos) -> Boolean) {
    private val points = ArrayList<Vec3>()
    private var usedMs: Long? = null
    private var lastPointMs = 0L
    private var lastTrailMs: Long? = null
    private var eye: Vec3? = null
    private var look: Vec3? = null
    private var firstNote: Float? = null
    private var shortTrailChecked = false

    var guess: BlockPos? = null
        private set

    private val sx = DoubleArray(N_COUNT)
    private val sy = DoubleArray(N_COUNT)
    private val sz = DoubleArray(N_COUNT)
    private val den = DoubleArray(N_COUNT)
    private val saa = DoubleArray(N_COUNT)
    private val scores = DoubleArray(N_COUNT)
    private var summed = 1

    val trail: List<Vec3> get() = points

    fun isTracing(now: Long) = usedMs?.let { now - it <= SPADE_WINDOW_MS } == true

    fun use(eye: Vec3, look: Vec3, now: Long): Boolean {
        if (lastTrailMs?.let { now - it < TRAIL_BUSY_MS } == true) return false
        if (points.isEmpty() && usedMs?.let { now - it < DOUBLE_CLICK_MS } == true) return false
        usedMs = now
        this.eye = eye
        this.look = look.normalize()
        points.clear()
        firstNote = null
        guess = null
        shortTrailChecked = false
        resetFits()
        return true
    }

    fun note(pitch: Float, now: Long) {
        if (firstNote == null && isTracing(now)) firstNote = pitch
    }

    fun particle(position: Vec3, now: Long): BlockPos? {
        lastTrailMs = now
        if (!isTracing(now)) return null
        points.lastOrNull()?.let { last ->
            val distance = last.distanceTo(position)
            if (distance > MAX_STEP || distance == 0.0 || now - lastPointMs > POINT_GAP_MS) return null
        }
        points += position
        lastPointMs = now
        if (points.size < 2) return null
        val next = when {
            points.size < FULL_TRAIL -> earlyGuess()
            guess == null -> fullTrailGuess()
            else -> null
        } ?: return null
        return move(next)
    }

    fun checkShortTrail(now: Long): BlockPos? {
        if (shortTrailChecked || points.size != SHORT_TRAIL || now - lastPointMs <= POINT_GAP_MS) return null
        shortTrailChecked = true
        return shortTrailGuess()?.let(::move)
    }

    fun reset() {
        points.clear()
        usedMs = null
        lastTrailMs = null
        guess = null
        firstNote = null
        resetFits()
    }

    private fun move(next: BlockPos): BlockPos? {
        if (next == guess) return null
        guess = next
        return next
    }

    private fun curveStart(): Pair<Vec3, Vec3>? {
        val p0 = points[0]
        val eye = eye
        val direction = if (eye != null && abs(p0.distanceTo(eye) - 1.0) < 0.05) p0.subtract(eye).normalize() else look ?: return null
        return p0 to p0.add(direction.scale(4.0)).add(0.0, 3.0, 0.0)
    }

    private fun earlyGuess(): BlockPos? {
        val (p0, p1) = curveStart() ?: return null
        for (end in curveEnds(p0, p1)) pickBlock(p0, p1, end)?.let { return it }
        return null
    }

    private fun shortTrailGuess(): BlockPos? {
        val (p0, p1) = curveStart() ?: return null
        val count = points.size.toDouble()
        val short = curveFits(p0, p1, count - 1, count).minByOrNull { it.first } ?: return null
        updateFits(p0, p1)
        if (scores[bestFit()] < short.first) return null
        return pickBlock(p0, p1, short.second)
    }

    private fun curveEnds(p0: Vec3, p1: Vec3): List<Vec3> {
        updateFits(p0, p1)
        val best = listOf(fitEnd(bestFit()))
        if (points.size >= 3) return best
        val good = ArrayList<Vec3>()
        for (k in 1..<N_COUNT - 1) {
            val score = scores[k]
            if (score <= scores[k - 1] && score <= scores[k + 1] && score < GOOD_SCORE) good += fitEnd(k)
        }
        if (good.isEmpty()) return best
        val note = firstNote
        val allowed = if (note == null) good else good.filter { noteAllows(note, it.distanceTo(p0)) }.ifEmpty { good }
        return allowed.sortedByDescending { it.distanceTo(p0) }
    }

    private fun resetFits() {
        sx.fill(0.0)
        sy.fill(0.0)
        sz.fill(0.0)
        den.fill(0.0)
        saa.fill(0.0)
        summed = 1
    }

    private fun updateFits(p0: Vec3, p1: Vec3) {
        while (summed < points.size) {
            val i = summed++
            val q = points[i]
            for (k in 0..<N_COUNT) {
                val t = i / (N_MIN + k * N_STEP)
                val u = 1 - t
                val a = u * u * u
                val b = 3 * u * u * t
                val c3 = 3 * u * t * t
                val c = c3 + t * t * t
                val ax = q.x - a * p0.x - b * p1.x
                val ay = q.y - a * p0.y - b * p1.y - 3 * c3
                val az = q.z - a * p0.z - b * p1.z
                sx[k] += c * ax
                sy[k] += c * ay
                sz[k] += c * az
                den[k] += c * c
                saa[k] += ax * ax + ay * ay + az * az
            }
        }
        for (k in 0..<N_COUNT) {
            val d = den[k]
            val residual = saa[k] - (sx[k] * sx[k] + sy[k] * sy[k] + sz[k] * sz[k]) / d
            val dx = sx[k] / d - p0.x
            val dy = sy[k] / d - p0.y
            val dz = sz[k] / d - p0.z
            val off = (N_PER_BLOCK * sqrt(dx * dx + dy * dy + dz * dz) + N_BASE - (N_MIN + k * N_STEP)) / N_SPREAD
            scores[k] = residual / (POINT_ERROR * POINT_ERROR) + off * off
        }
    }

    private fun bestFit(): Int {
        var best = 0
        for (k in 1..<N_COUNT) if (scores[k] < scores[best]) best = k
        return best
    }

    private fun fitEnd(k: Int) = Vec3(sx[k] / den[k], sy[k] / den[k], sz[k] / den[k])

    private fun curveFits(p0: Vec3, p1: Vec3, minN: Double, maxN: Double): List<Pair<Double, Vec3>> {
        val fits = ArrayList<Pair<Double, Vec3>>()
        var step = 0
        while (minN + step * N_STEP <= maxN) {
            val n = minN + step++ * N_STEP
            var nx = 0.0
            var ny = 0.0
            var nz = 0.0
            var sum = 0.0
            for (i in 1..<points.size) {
                val t = i / n
                val u = 1 - t
                val c = 3 * u * t * t + t * t * t
                val a = u * u * u
                val b = 3 * u * u * t
                val q = points[i]
                nx += c * (q.x - a * p0.x - b * p1.x)
                ny += c * (q.y - a * p0.y - b * p1.y - 9 * u * t * t)
                nz += c * (q.z - a * p0.z - b * p1.z)
                sum += c * c
            }
            val p3 = Vec3(nx / sum, ny / sum, nz / sum)
            val off = (N_PER_BLOCK * p3.distanceTo(p0) + N_BASE - n) / N_SPREAD
            fits += residual(p0, p1, p3, n) / (POINT_ERROR * POINT_ERROR) + off * off to p3
        }
        return fits
    }

    private fun noteAllows(pitch: Float, distance: Double): Boolean {
        val q = (pitch * 63.0).roundToInt()
        val low = (q - 0.5 - NOTE_BASE) / NOTE_PER_BLOCK - NOTE_SLACK
        val high = (q + 0.5 - NOTE_BASE) / NOTE_PER_BLOCK + NOTE_SLACK
        return distance in low..high
    }

    private fun residual(p0: Vec3, p1: Vec3, p3: Vec3, n: Double): Double {
        var total = 0.0
        for (i in 1..<points.size) {
            val t = i / n
            val u = 1 - t
            val a = u * u * u
            val b = 3 * u * u * t
            val c = 3 * u * t * t
            val d = t * t * t
            val q = points[i]
            val x = a * p0.x + b * p1.x + (c + d) * p3.x - q.x
            val y = a * p0.y + b * p1.y + (c + d) * p3.y + 3 * c - q.y
            val z = a * p0.z + b * p1.z + (c + d) * p3.z - q.z
            total += x * x + y * y + z * z
        }
        return total
    }

    private fun fitScore(p0: Vec3, p1: Vec3, p3: Vec3): Double {
        val n0 = N_PER_BLOCK * p3.distanceTo(p0) + N_BASE
        var best = Double.MAX_VALUE
        var step = 0
        while (step * FIT_STEP <= 2 * FIT_SLACK) {
            val n = n0 - FIT_SLACK + step++ * FIT_STEP
            val off = (n0 - n) / N_SPREAD
            best = min(best, residual(p0, p1, p3, n) / (POINT_ERROR * POINT_ERROR) + off * off)
        }
        return best
    }

    private fun pickBlock(p0: Vec3, p1: Vec3, end: Vec3): BlockPos? {
        val cx = floor(end.x).toInt()
        val cy = (end.y - 1).roundToInt()
        val cz = floor(end.z).toInt()
        var best: BlockPos? = null
        var bestScore = Double.MAX_VALUE
        for (dx in -PICK_SIDE..PICK_SIDE) for (dz in -PICK_SIDE..PICK_SIDE) for (dy in -PICK_UP..PICK_UP) {
            val block = BlockPos(cx + dx, cy + dy, cz + dz)
            if (!canHold(block)) continue
            val score = fitScore(p0, p1, Vec3(block.x + 0.5, block.y + 1.0, block.z + 0.5))
            if (score < bestScore) {
                bestScore = score
                best = block
            }
        }
        return best
    }

    private fun fullTrailGuess(): BlockPos? {
        val end = SpadeTrailFit.extrapolate(points) ?: return null
        val block = BlockPos(floor(end.x).toInt(), floor(end.y - 0.5).toInt(), floor(end.z).toInt())
        if (canHold(block)) return block
        var best: BlockPos? = null
        var bestDistance = Double.MAX_VALUE
        for (dx in -1..1) for (dz in -1..1) for (dy in -1..1) {
            val candidate = block.offset(dx, dy, dz)
            if (!canHold(candidate)) continue
            val distance = Vec3(candidate.x + 0.5, candidate.y + 1.0, candidate.z + 0.5).distanceToSqr(end)
            if (distance < bestDistance) {
                bestDistance = distance
                best = candidate
            }
        }
        return best ?: block
    }

    private companion object {
        const val SPADE_WINDOW_MS = 3000L
        const val POINT_GAP_MS = 300L
        const val DOUBLE_CLICK_MS = 300L
        const val TRAIL_BUSY_MS = 200L
        const val MAX_STEP = 3.0
        const val FULL_TRAIL = 10
        const val SHORT_TRAIL = 3
        const val N_PER_BLOCK = 0.52518
        const val N_BASE = 0.179
        const val N_SPREAD = 0.12
        const val POINT_ERROR = 0.002
        const val PICK_SIDE = 3
        const val PICK_UP = 2
        const val N_MIN = 5.0
        const val N_STEP = 0.01
        const val N_COUNT = 19501
        const val GOOD_SCORE = 25.0
        const val FIT_SLACK = 0.6
        const val FIT_STEP = 0.02
        const val NOTE_BASE = 30.87
        const val NOTE_PER_BLOCK = 0.0214
        const val NOTE_SLACK = 20.0
    }
}

internal object SpadeTrailFit {
    fun extrapolate(points: List<Vec3>): Vec3? {
        if (points.size < 4) return null
        val xs = fit(points.map { it.x }) ?: return null
        val ys = fit(points.map { it.y }) ?: return null
        val zs = fit(points.map { it.z }) ?: return null
        val derivative = Vec3(derivative(xs), derivative(ys), derivative(zs))
        val length = derivative.length()
        if (length == 0.0) return null
        val controlDistance = sqrt(24 * sin(pitchFrom(derivative) - PI) + 25)
        val t = 3 * controlDistance / length
        return Vec3(evaluate(xs, t), evaluate(ys, t), evaluate(zs, t))
    }

    private fun fit(values: List<Double>): DoubleArray? {
        val size = DEGREE + 1
        val matrix = Array(size) { DoubleArray(size + 1) }
        values.forEachIndexed { index, value ->
            val powers = DoubleArray(size * 2 - 1).also { it[0] = 1.0 }
            for (p in 1 until powers.size) powers[p] = powers[p - 1] * index
            for (row in 0 until size) {
                for (column in 0 until size) matrix[row][column] += powers[row + column]
                matrix[row][size] += powers[row] * value
            }
        }
        return solve(matrix)
    }

    private fun solve(matrix: Array<DoubleArray>): DoubleArray? {
        val size = matrix.size
        for (column in 0 until size) {
            val pivot = (column until size).maxBy { abs(matrix[it][column]) }
            if (abs(matrix[pivot][column]) < 1e-12) return null
            val swap = matrix[pivot]
            matrix[pivot] = matrix[column]
            matrix[column] = swap
            for (row in 0 until size) {
                if (row == column) continue
                val factor = matrix[row][column] / matrix[column][column]
                for (k in column..size) matrix[row][k] -= factor * matrix[column][k]
            }
        }
        return DoubleArray(size) { matrix[it][size] / matrix[it][it] }
    }

    private fun evaluate(coefficients: DoubleArray, t: Double): Double =
        coefficients.foldRight(0.0) { coefficient, result -> result * t + coefficient }

    private fun derivative(coefficients: DoubleArray): Double = coefficients[1]

    private fun pitchFrom(derivative: Vec3): Double {
        val horizontal = sqrt(derivative.x * derivative.x + derivative.z * derivative.z)
        val target = -atan2(derivative.y, horizontal)
        var guess = target
        var low = -PI / 2
        var high = PI / 2
        repeat(100) {
            val result = atan2(sin(guess) - 0.75, cos(guess))
            if (result == target) return guess
            if (result < target) low = guess else high = guess
            guess = (low + high) / 2
        }
        return guess
    }

    private const val DEGREE = 3
}
