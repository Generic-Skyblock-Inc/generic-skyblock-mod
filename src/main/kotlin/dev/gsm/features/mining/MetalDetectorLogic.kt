package dev.gsm.features.mining

import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.util.stripFormatting
import kotlin.math.abs
import kotlin.math.sqrt

internal object MetalDetectorLogic {
    private val treasure = Regex("""TREASURE: (\d+(?:\.\d+)?)m""")
    private val keeper = Regex("""Keeper of (\w+)""")
    private val treasureFound = Regex("""^You found .+ with your Metal Detector!$""")

    private val keeperOffsets = mapOf(
        "Diamond" to Position(33, 0, 3),
        "Lapis" to Position(-33, 0, -3),
        "Emerald" to Position(-3, 0, 33),
        "Gold" to Position(3, 0, -33),
    )

    private val chestOffsets = listOf(
        Position(-38, -22, 26), Position(38, -22, -26), Position(-40, -22, 18), Position(-41, -20, 22),
        Position(-5, -21, 16), Position(40, -22, -30), Position(-42, -20, -28), Position(-43, -22, -40),
        Position(42, -19, -41), Position(43, -21, -16), Position(-1, -22, -20), Position(6, -21, 28),
        Position(7, -21, 11), Position(7, -21, 22), Position(-12, -21, -44), Position(12, -22, 31),
        Position(12, -22, -22), Position(12, -21, 7), Position(12, -21, -43), Position(-14, -21, 43),
        Position(-14, -21, 22), Position(-17, -21, 20), Position(-20, -22, 0), Position(1, -21, 20),
        Position(19, -22, 29), Position(20, -22, 0), Position(20, -21, -26), Position(-23, -22, 40),
        Position(22, -21, -14), Position(-24, -22, 12), Position(23, -22, 26), Position(23, -22, -39),
        Position(24, -22, 27), Position(25, -22, 17), Position(29, -21, -44), Position(-31, -21, -12),
        Position(-31, -21, -40), Position(30, -21, -25), Position(-32, -21, -40), Position(-36, -20, 42),
        Position(-37, -21, -14), Position(-37, -21, -22),
    )

    data class Point(val x: Double, val y: Double, val z: Double)

    fun treasureDistance(actionbar: String): Double? =
        treasure.find(stripFormatting(actionbar))?.groupValues?.get(1)?.toDoubleOrNull()

    fun minesCenter(keeperName: String, keeperBlock: Position): Position? {
        val gem = keeper.matchEntire(stripFormatting(keeperName).trim())?.groupValues?.get(1) ?: return null
        val offset = keeperOffsets[gem] ?: return null
        return keeperBlock + offset
    }

    fun isTreasureFound(raw: String): Boolean = treasureFound.matches(stripFormatting(raw).trim())

    fun chestSpots(center: Position): List<Position> = chestOffsets.map { center + it }

    sealed interface Outcome {
        data object Waiting : Outcome
        data class Narrowed(val remaining: Int) : Outcome
        data object Failed : Outcome
    }

    class Solver {
        private var lastCenter: Position? = null
        private var lastReading: Pair<Double, Point>? = null
        private var failedAt: Pair<Point, Position>? = null

        var candidates: List<Position>? = null
            private set

        fun read(distance: Double, player: Point, center: Position): Outcome {
            if (!distance.isFinite() || distance < 0.0) return Outcome.Waiting
            if (lastCenter != center) {
                reset()
                lastCenter = center
            }
            if (failedAt?.let { (pt, c) -> c == center && samePoint(pt, player) } == true) return Outcome.Waiting
            failedAt = null
            val previous = lastReading
            lastReading = distance to player
            if (previous == null || previous.first != distance || !samePoint(previous.second, player)) return Outcome.Waiting
            val before = candidates
            val pool = before ?: chestSpots(center)
            val next = pool.filter { abs(detectorDistance(player, it) - distance) < TOLERANCE }
            if (next.isEmpty()) {
                candidates = null
                lastReading = null
                failedAt = player to center
                return Outcome.Failed
            }
            candidates = next
            return if (before?.size == next.size) Outcome.Waiting else Outcome.Narrowed(next.size)
        }

        fun reset() {
            lastCenter = null
            lastReading = null
            failedAt = null
            candidates = null
        }
    }

    fun detectorDistance(player: Point, chest: Position): Double {
        val dx = player.x - chest.x
        val dy = player.y - (chest.y + 1)
        val dz = player.z - chest.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun samePoint(a: Point, b: Point): Boolean {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return dx * dx + dy * dy + dz * dz <= POSITION_EPSILON_SQ
    }

    private operator fun Position.plus(other: Position) = Position(x + other.x, y + other.y, z + other.z)

    private const val TOLERANCE = 0.25
    private const val POSITION_EPSILON_SQ = 0.01
}
