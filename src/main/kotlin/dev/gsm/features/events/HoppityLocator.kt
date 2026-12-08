package dev.gsm.features.events

import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.JsonFiles
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

internal class CubicPathFit {
    private val points = ArrayList<Vec3>()

    val size: Int get() = points.size

    fun add(point: Vec3) {
        points += point
    }

    fun last(): Vec3? = points.lastOrNull()

    fun contains(point: Vec3, toleranceSq: Double): Boolean = points.any { it.distanceToSqr(point) < toleranceSq }

    fun clear() = points.clear()

    fun extrapolate(): Vec3? {
        if (points.size <= DEGREE) return null
        val x = fit { it.x } ?: return null
        val y = fit { it.y } ?: return null
        val z = fit { it.z } ?: return null
        val derivative = Vec3(slope(x), slope(y), slope(z))
        val speed = derivative.length()
        if (speed < 1e-9) return null
        val t = 3 * controlPointDistance(derivative) / speed
        return Vec3(at(x, t), at(y, t), at(z, t))
    }

    private fun fit(axis: (Vec3) -> Double): DoubleArray? {
        val size = DEGREE + 1
        val matrix = Array(size) { DoubleArray(size + 1) }
        points.forEachIndexed { index, point ->
            val powers = DoubleArray(size) { power -> index.toDouble().pow(power) }
            val value = axis(point)
            for (row in 0 until size) {
                for (column in 0 until size) matrix[row][column] += powers[row] * powers[column]
                matrix[row][size] += powers[row] * value
            }
        }
        return solve(matrix)
    }

    private fun solve(matrix: Array<DoubleArray>): DoubleArray? {
        val size = matrix.size
        for (pivot in 0 until size) {
            val best = (pivot until size).maxBy { abs(matrix[it][pivot]) }
            if (abs(matrix[best][pivot]) < 1e-12) return null
            val swap = matrix[pivot]
            matrix[pivot] = matrix[best]
            matrix[best] = swap
            for (row in 0 until size) {
                if (row == pivot) continue
                val factor = matrix[row][pivot] / matrix[pivot][pivot]
                for (column in pivot..size) matrix[row][column] -= factor * matrix[pivot][column]
            }
        }
        return DoubleArray(size) { matrix[it][size] / matrix[it][it] }
    }

    private fun slope(coefficients: DoubleArray): Double = coefficients[1]

    private fun at(coefficients: DoubleArray, t: Double): Double = coefficients.foldRight(0.0) { coefficient, total -> total * t + coefficient }

    private fun controlPointDistance(derivative: Vec3): Double {
        val horizontal = sqrt(derivative.x * derivative.x + derivative.z * derivative.z)
        val pitch = launchPitch(-atan2(derivative.y, horizontal))
        return sqrt(24 * sin(pitch - PI) + 25)
    }

    private fun launchPitch(observed: Double): Double {
        var low = -PI / 2
        var high = PI / 2
        repeat(PITCH_STEPS) {
            val guess = (low + high) / 2
            if (atan2(sin(guess) - 0.75, cos(guess)) < observed) low = guess else high = guess
        }
        return (low + high) / 2
    }

    private companion object {
        const val DEGREE = 3
        const val PITCH_STEPS = 60
    }
}

internal class EggLocatorTrail(private val windowMs: Long = TRAIL_WINDOW_MS) {
    private val fit = CubicPathFit()
    private var usedAt: Long? = null

    fun use(now: Long): Boolean {
        if (usedAt?.let { now - it < windowMs } == true) return false
        usedAt = now
        fit.clear()
        return true
    }

    fun particle(position: Vec3, origin: Vec3, now: Long): Vec3? {
        val used = usedAt ?: return null
        if (now - used > windowMs) return null
        val last = fit.last()
        if (last == null) {
            if (position.distanceToSqr(origin) > START_RANGE_SQ) return null
        } else {
            if (position.distanceToSqr(last) > STEP_SQ || fit.contains(position, REPEAT_SQ)) return null
        }
        fit.add(position)
        return if (last == null) null else fit.extrapolate()
    }

    fun reset() {
        usedAt = null
        fit.clear()
    }

    private companion object {
        const val TRAIL_WINDOW_MS = 5_000L
        const val START_RANGE_SQ = 9.0
        const val STEP_SQ = 9.0
        const val REPEAT_SQ = 0.0001
    }
}

internal object HoppityEggLocations {
    @Serializable
    private data class Constant(
        val apiEggLocations: Map<String, Map<String, String>> = emptyMap(),
        @SerialName("hitman_costs") val hitmanCosts: List<Long> = emptyList(),
    )

    data class Data(val eggs: Map<String, List<BlockPos>>, val hitmanSlotCosts: List<Long>)

    private val file = SkyHanniRepo.constant("HoppityEggLocations", ::parse)

    fun known(island: SkyBlockIsland): List<BlockPos> {
        val key = repoKeys[island] ?: return emptyList()
        return file.value?.eggs?.get(key).orEmpty()
    }

    fun hitmanSlotCosts(): List<Long> = file.value?.hitmanSlotCosts.orEmpty()

    fun parse(content: String): Data {
        val constant = JsonFiles.compactJson.decodeFromString<Constant>(content)
        val eggs = constant.apiEggLocations.mapValues { (_, eggs) -> eggs.values.mapNotNull(::position) }
        return Data(eggs, constant.hitmanCosts.filter { it > 0 })
    }

    fun snap(guess: Vec3, known: List<BlockPos>): BlockPos? {
        if (known.isEmpty()) return BlockPos.containing(guess)
        val closest = known.minByOrNull { Vec3.atLowerCornerOf(it).distanceToSqr(guess) } ?: return null
        return closest.takeIf { Vec3.atLowerCornerOf(it).distanceToSqr(guess) <= SNAP_RANGE_SQ }
    }

    private fun position(text: String): BlockPos? {
        val parts = text.split(':').map { it.trim().toIntOrNull() ?: return null }
        return if (parts.size == 3) BlockPos(parts[0], parts[1], parts[2]) else null
    }

    private val repoKeys = mapOf(
        SkyBlockIsland.HUB to "HUB",
        SkyBlockIsland.THE_PARK to "THE_PARK",
        SkyBlockIsland.GOLD_MINE to "GOLD_MINES",
        SkyBlockIsland.DEEP_CAVERNS to "DEEP_CAVERNS",
        SkyBlockIsland.DWARVEN_MINES to "DWARVEN_MINES",
        SkyBlockIsland.CRYSTAL_HOLLOWS to "CRYSTAL_HOLLOWS",
        SkyBlockIsland.FARMING_ISLANDS to "THE_FARMING_ISLANDS",
        SkyBlockIsland.SPIDERS_DEN to "SPIDER_DEN",
        SkyBlockIsland.THE_END to "THE_END",
        SkyBlockIsland.CRIMSON_ISLE to "CRIMSON_ISLE",
        SkyBlockIsland.DUNGEON_HUB to "DUNGEON_HUB",
        SkyBlockIsland.BACKWATER_BAYOU to "BACKWATER_BAYOU",
        SkyBlockIsland.GALATEA to "GALATEA",
        SkyBlockIsland.LOTUS_ATOLL to "LOTUS_ATOLL",
        SkyBlockIsland.TORRHUS_CANYON to "TORRHUS_CANYON",
    )

    private const val SNAP_RANGE_SQ = 25.0
}

internal object HoppityEggStands {
    private val textures = setOf(
        "a49333d85b8a315d0336eb2df37d8a714ca24c51b8c6074f1b5b927deb516c24",
        "7ae6d2d31d8167bcaf95293b68a4acd872d66e751db5a34f2cbc6766a0356d0a",
        "e5e36165819fd2850f98552edcd763ff986313119283c126ace0c4cc495e76a8",
    )

    fun isEggTexture(hash: String?): Boolean = hash != null && hash in textures
}
