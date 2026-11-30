package dev.gsm.features.farming

import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

internal object GardenPlotsLogic {
    const val PLOT_SIZE = 96
    private const val HALF = PLOT_SIZE / 2
    private const val GRID = PlotsWidgetLogic.SIZE
    private const val CENTER = GRID / 2

    data class PlotArea(val plot: String, val minX: Int, val minZ: Int) {
        val maxX: Int get() = minX + PLOT_SIZE
        val maxZ: Int get() = minZ + PLOT_SIZE
        val centerX: Double get() = minX + HALF.toDouble()
        val centerZ: Double get() = minZ + HALF.toDouble()
    }

    fun area(plot: String): PlotArea? {
        val index = PlotsWidgetLogic.indexOf(plot) ?: return null
        val name = PlotsWidgetLogic.plotAt(index) ?: return null
        return PlotArea(name, (index % GRID - CENTER) * PLOT_SIZE - HALF, (index / GRID - CENTER) * PLOT_SIZE - HALF)
    }

    fun plotAt(x: Double, z: Double): String? {
        val column = floor((x + HALF) / PLOT_SIZE).toInt() + CENTER
        val row = floor((z + HALF) / PLOT_SIZE).toInt() + CENTER
        if (column !in 0 until GRID || row !in 0 until GRID) return null
        return PlotsWidgetLogic.plotAt(row * GRID + column)
    }

    fun isVacuum(id: String?): Boolean = id != null && id in vacuums

    private val vacuums = setOf(
        "SKYMART_VACUUM", "SKYMART_TURBO_VACUUM", "SKYMART_HYPER_VACUUM", "INFINI_VACUUM", "INFINI_VACUUM_HOOVERIUS",
    )

    class PestGuesser {
        private val points = mutableListOf<Vec3>()
        var guess: Vec3? = null
            private set

        val isEmpty: Boolean get() = points.isEmpty()

        fun add(point: Vec3, player: Vec3): Boolean {
            if (!point.x.isFinite() || !point.y.isFinite() || !point.z.isFinite()) return false
            val last = points.lastOrNull()
            if (last == null) {
                if (point.distanceTo(player) > START_DISTANCE) return false
                points.add(point)
                return false
            }
            if (last.distanceTo(point) > STEP_DISTANCE) return false
            if (points.any { it.distanceToSqr(point) < REPEAT_TOLERANCE_SQ }) return false
            points.add(point)
            solve()?.let { guess = it }
            return true
        }

        fun reset() {
            points.clear()
            guess = null
        }

        private fun solve(): Vec3? {
            if (points.size <= DEGREE) return null
            val xs = fit(points.map { it.x }) ?: return null
            val ys = fit(points.map { it.y }) ?: return null
            val zs = fit(points.map { it.z }) ?: return null
            val derivative = Vec3(xs[1], ys[1], zs[1])
            val length = derivative.length()
            if (length == 0.0) return null
            val t = 3 * pitchWeight(derivative) / length
            return Vec3(evaluate(xs, t), evaluate(ys, t), evaluate(zs, t)).takeIf { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() }
        }
    }

    fun fit(values: List<Double>, degree: Int = DEGREE): DoubleArray? {
        val size = degree + 1
        val normal = Array(size) { DoubleArray(size + 1) }
        for ((index, value) in values.withIndex()) {
            val powers = DoubleArray(size) { power -> index.toDouble().pow(power) }
            for (row in 0 until size) {
                for (column in 0 until size) normal[row][column] += powers[row] * powers[column]
                normal[row][size] += powers[row] * value
            }
        }
        for (pivot in 0 until size) {
            val best = (pivot until size).maxBy { abs(normal[it][pivot]) }
            if (abs(normal[best][pivot]) < SINGULAR) return null
            normal[pivot] = normal[best].also { normal[best] = normal[pivot] }
            for (row in 0 until size) {
                if (row == pivot) continue
                val factor = normal[row][pivot] / normal[pivot][pivot]
                for (column in pivot..size) normal[row][column] -= factor * normal[pivot][column]
            }
        }
        return DoubleArray(size) { normal[it][size] / normal[it][it] }
    }

    fun evaluate(coefficients: DoubleArray, t: Double): Double = coefficients.foldRight(0.0) { coefficient, total -> total * t + coefficient }

    private fun pitchWeight(derivative: Vec3): Double = sqrt(24 * sin(pitchFromDerivative(derivative) - PI) + 25)

    private fun pitchFromDerivative(derivative: Vec3): Double {
        val horizontal = sqrt(derivative.x * derivative.x + derivative.z * derivative.z)
        val target = -atan2(derivative.y, horizontal)
        var low = -PI / 2
        var high = PI / 2
        var guess = target
        repeat(PITCH_STEPS) {
            val result = atan2(sin(guess) - 0.75, cos(guess))
            if (result == target) return guess
            if (result < target) low = guess else high = guess
            guess = (low + high) / 2
        }
        return guess
    }

    private const val DEGREE = 3
    private const val START_DISTANCE = 5.0
    private const val STEP_DISTANCE = 3.0
    private const val REPEAT_TOLERANCE_SQ = 0.0001
    private const val SINGULAR = 1e-12
    private const val PITCH_STEPS = 100
}
