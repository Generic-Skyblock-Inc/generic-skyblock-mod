package dev.gsm.features.dungeons.blood

import kotlin.math.abs
import kotlin.math.floor

internal data class MotionSample(val tick: Long, val x: Double, val y: Double, val z: Double)

internal data class BallisticFit(
    val originTick: Long,
    val x0: Double,
    val vx: Double,
    val y0: Double,
    val vy: Double,
    val ay: Double,
    val z0: Double,
    val vz: Double,
) {
    fun x(tick: Long): Double = x0 + vx * (tick - originTick)

    fun z(tick: Long): Double = z0 + vz * (tick - originTick)

    fun y(tick: Long): Double {
        val t = (tick - originTick).toDouble()
        return y0 + vy * t + 0.5 * ay * t * t
    }

    fun verticalSpeed(tick: Long): Double = vy + ay * (tick - originTick)
}

internal data class Landing(val tick: Long, val x: Double, val y: Double, val z: Double)

internal object BallisticFitter {
    const val MIN_SAMPLES = 3
    private const val MIN_DESCENT_PER_TICK = 0.05
    private const val MIN_GRAVITY = 0.02

    fun fit(samples: List<MotionSample>): BallisticFit? {
        if (samples.size < MIN_SAMPLES || samples.map { it.tick }.distinct().size < MIN_SAMPLES) return null
        val origin = samples.first().tick
        val times = samples.map { (it.tick - origin).toDouble() }
        val (x0, vx) = linear(times, samples.map { it.x }) ?: return null
        val (z0, vz) = linear(times, samples.map { it.z }) ?: return null
        val (y0, vy, halfAy) = quadratic(times, samples.map { it.y }) ?: return null
        return BallisticFit(origin, x0, vx, y0, vy, 2.0 * halfAy, z0, vz)
    }

    fun landing(fit: BallisticFit, fromTick: Long, maxTicks: Int, isSolid: (Int, Int, Int) -> Boolean): Landing? {
        if (fit.verticalSpeed(fromTick) > -MIN_DESCENT_PER_TICK && fit.ay > -MIN_GRAVITY) return null
        var previousY = fit.y(fromTick)
        if (isSolid(block(fit.x(fromTick)), block(previousY), block(fit.z(fromTick)))) return null
        for (tick in fromTick + 1..fromTick + maxTicks) {
            val x = fit.x(tick)
            val y = fit.y(tick)
            val z = fit.z(tick)
            if (y < previousY) {
                for (blockY in block(previousY) downTo block(y - CONTACT_EPSILON)) {
                    if (isSolid(block(x), blockY, block(z))) return Landing(tick, x, blockY + 1.0, z)
                }
            }
            previousY = y
        }
        return null
    }

    private fun block(value: Double): Int = floor(value).toInt()

    private fun linear(times: List<Double>, values: List<Double>): Pair<Double, Double>? {
        val meanT = times.average()
        val meanV = values.average()
        var covariance = 0.0
        var variance = 0.0
        for (i in times.indices) {
            covariance += (times[i] - meanT) * (values[i] - meanV)
            variance += (times[i] - meanT) * (times[i] - meanT)
        }
        if (variance == 0.0) return null
        val slope = covariance / variance
        return (meanV - slope * meanT) to slope
    }

    private fun quadratic(times: List<Double>, values: List<Double>): Triple<Double, Double, Double>? {
        val sums = DoubleArray(5)
        val rhs = DoubleArray(3)
        for (i in times.indices) {
            var power = 1.0
            for (p in 0..4) {
                sums[p] += power
                if (p < 3) rhs[p] += power * values[i]
                power *= times[i]
            }
        }
        val matrix = Array(3) { row -> DoubleArray(3) { column -> sums[row + column] } }
        val solution = solve(matrix, rhs) ?: return null
        return Triple(solution[0], solution[1], solution[2])
    }

    private fun solve(matrix: Array<DoubleArray>, rhs: DoubleArray): DoubleArray? {
        val size = rhs.size
        for (column in 0 until size) {
            val pivot = (column until size).maxBy { abs(matrix[it][column]) }
            if (abs(matrix[pivot][column]) < SINGULAR) return null
            matrix[column] = matrix[pivot].also { matrix[pivot] = matrix[column] }
            rhs[column] = rhs[pivot].also { rhs[pivot] = rhs[column] }
            for (row in column + 1 until size) {
                val factor = matrix[row][column] / matrix[column][column]
                for (k in column until size) matrix[row][k] -= factor * matrix[column][k]
                rhs[row] -= factor * rhs[column]
            }
        }
        val result = DoubleArray(size)
        for (row in size - 1 downTo 0) {
            var sum = rhs[row]
            for (k in row + 1 until size) sum -= matrix[row][k] * result[k]
            result[row] = sum / matrix[row][row]
        }
        return result
    }

    private const val SINGULAR = 1e-9
    private const val CONTACT_EPSILON = 1e-7
}

internal class BloodMobTracker(
    private val fitSamples: Int = DEFAULT_FIT_SAMPLES,
    private val collectTicks: Long = DEFAULT_COLLECT_TICKS,
    private val lookaheadTicks: Int = DEFAULT_LOOKAHEAD_TICKS,
) {
    private class Track(val rest: MotionSample) {
        val samples = mutableListOf(rest)
        var moveStartTick: Long? = null
        var landing: Landing? = null
    }

    private val tracks = HashMap<Int, Track>()

    fun observe(id: Int, sample: MotionSample, isSolid: (Int, Int, Int) -> Boolean): Landing? {
        val track = tracks.getOrPut(id) { Track(sample) }
        val moveStartTick = track.moveStartTick
            ?: sample.tick.takeIf { sample.movedFrom(track.rest) }?.also { track.moveStartTick = it }
        if (moveStartTick == null) {
            track.samples[0] = sample
            return null
        }
        val collecting = track.samples.size < fitSamples && sample.tick - moveStartTick <= collectTicks
        val last = track.samples.last()
        if (collecting && (last.x != sample.x || last.y != sample.y || last.z != sample.z)) {
            track.samples += sample
            track.landing = BallisticFitter.fit(track.samples)?.let { BallisticFitter.landing(it, sample.tick, lookaheadTicks, isSolid) }
        }
        return track.landing
    }

    fun pending(tick: Long): Map<Int, Landing> = buildMap {
        for ((id, track) in tracks) track.landing?.takeIf { it.tick > tick }?.let { put(id, it) }
    }

    fun retain(present: Set<Int>) {
        tracks.keys.retainAll(present)
    }

    fun clear() = tracks.clear()

    private fun MotionSample.movedFrom(other: MotionSample): Boolean {
        val dx = x - other.x
        val dy = y - other.y
        val dz = z - other.z
        return dx * dx + dy * dy + dz * dz > MOVE_EPSILON * MOVE_EPSILON
    }

    companion object {
        const val DEFAULT_FIT_SAMPLES = 6
        const val DEFAULT_COLLECT_TICKS = 20L
        const val DEFAULT_LOOKAHEAD_TICKS = 100
        private const val MOVE_EPSILON = 0.01
    }
}
