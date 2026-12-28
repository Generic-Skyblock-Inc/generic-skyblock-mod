package dev.gsm.features.dungeons

import net.minecraft.core.Direction
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal data class BowShot(val speed: Double, val yawOffsets: List<Float>)

internal data class ArrowFlight(val points: List<Vec3>, val mobIndex: Int? = null, val blockFace: Direction? = null)

internal object ArrowTrajectoryLogic {
    const val FULL_SPEED = 3.0
    const val EYE_TO_ARROW = 0.1
    private const val DRAG = 0.99
    private const val GRAVITY = 0.05
    private const val MAX_TICKS = 100
    private const val HITBOX_MARGIN = 0.3
    private const val EDGE_STEPS = 10
    private const val SIGHT_RANGE = 512.0
    private const val MIN_DRAW_POWER = 0.1f
    private const val TERMINATOR = "TERMINATOR"
    private val terminatorYaws = listOf(0f, -5f, 5f)
    private val singleYaw = listOf(0f)

    fun shot(itemId: String?, shortbow: Boolean, drawPower: Float?): BowShot? {
        val yaws = if (itemId == TERMINATOR) terminatorYaws else singleYaw
        if (shortbow || drawPower == null) return BowShot(FULL_SPEED, yaws)
        return if (drawPower < MIN_DRAW_POWER) null else BowShot(FULL_SPEED * drawPower, yaws)
    }

    fun flight(start: Vec3, direction: Vec3, speed: Double, mobs: List<AABB>, blockHit: (Vec3, Vec3) -> BlockHitResult?): ArrowFlight {
        val points = mutableListOf(start)
        var from = start
        var velocity = direction.scale(speed)
        repeat(MAX_TICKS) {
            val next = from.add(velocity)
            val block = blockHit(from, next)
            val end = block?.location ?: next
            val (index, hit) = mobs.withIndex()
                .mapNotNull { (index, box) -> box.inflate(HITBOX_MARGIN).clip(from, end).orElse(null)?.let { index to it } }
                .minByOrNull { (_, hit) -> from.distanceToSqr(hit) } ?: (null to end)
            points += hit
            if (index != null) return ArrowFlight(points, mobIndex = index)
            if (block != null) return ArrowFlight(points, blockFace = block.direction)
            from = next
            velocity = velocity.scale(DRAG).subtract(0.0, GRAVITY, 0.0)
        }
        return ArrowFlight(points)
    }

    fun uncovered(from: Vec3, to: Vec3, covered: (Vec3) -> Boolean): Pair<Vec3, Vec3>? {
        val startCovered = covered(from)
        val endCovered = covered(to)
        if (startCovered && endCovered) return null
        if (!startCovered && !endCovered) return from to to
        var shown = if (startCovered) to else from
        var hidden = if (startCovered) from else to
        repeat(EDGE_STEPS) {
            val middle = shown.lerp(hidden, 0.5)
            if (covered(middle)) hidden = middle else shown = middle
        }
        return if (startCovered) shown to to else from to shown
    }

    fun boxCovers(camera: Vec3, box: AABB, point: Vec3): Boolean =
        box.clip(camera, camera.add(point.subtract(camera).normalize().scale(SIGHT_RANGE))).isPresent

    fun ringCovers(camera: Vec3, center: Vec3, face: Direction, radius: Double, point: Vec3): Boolean {
        val sight = point.subtract(camera)
        val toward = sight.dot(face.unitVec3)
        if (toward >= 0.0) return false
        val reach = center.subtract(camera).dot(face.unitVec3) / toward
        return reach > 0.0 && camera.add(sight.scale(reach)).distanceTo(center) <= radius
    }

    fun ring(center: Vec3, face: Direction, radius: Double, segments: Int): List<Vec3> {
        val normal = face.unitVec3
        val side = if (face.axis == Direction.Axis.Y) Vec3(1.0, 0.0, 0.0) else Vec3(0.0, 1.0, 0.0)
        val across = normal.cross(side)
        return List(segments) { segment ->
            val angle = 2 * PI * segment / segments
            center.add(side.scale(radius * cos(angle))).add(across.scale(radius * sin(angle)))
        }
    }
}
