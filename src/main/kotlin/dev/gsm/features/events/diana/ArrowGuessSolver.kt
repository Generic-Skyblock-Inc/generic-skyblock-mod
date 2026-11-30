package dev.gsm.features.events.diana

import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

internal class ArrowGuessSolver(private val isValid: (BlockPos) -> Boolean) {
    data class Ray(val origin: Vec3, val direction: Vec3)

    private val points = LinkedHashSet<Vec3>()
    private val recentArrows = HashMap<Ray, Long>()
    private var lastPointMs = 0L

    fun reset() {
        points.clear()
    }

    fun clear() {
        reset()
        recentArrows.clear()
    }

    fun particle(position: Vec3, color: ArrowColor, now: Long): List<BlockPos>? {
        if (now - lastPointMs > STALE_MS || points.size >= MAX_POINTS) points.clear()
        lastPointMs = now
        points += position
        val ray = detect() ?: return null
        points.clear()
        recentArrows.values.removeAll { now - it > RECENT_ARROW_MS }
        if (recentArrows.put(ray, now) != null) return null
        return candidates(ray, color.range)
    }

    internal fun detect(): Ray? {
        val line = findLine() ?: return null
        val nearStart = neighbours(line[1])
        val nearEnd = neighbours(line[line.size - 2])
        val (base, tip) = when {
            nearStart == NEAR_TIP && nearEnd == NEAR_BASE -> line.last() to line.first()
            nearStart == NEAR_BASE && nearEnd == NEAR_TIP -> line.first() to line.last()
            else -> return null
        }
        val origin = base.subtract(0.0, ARROW_HEIGHT, 0.0)
        val direction = tip.subtract(0.0, ARROW_HEIGHT, 0.0).subtract(origin).normalize()
        return Ray(origin, direction)
    }

    internal fun candidates(ray: Ray, range: IntRange): List<BlockPos> {
        if (!inside(HUB_BOUNDS, ray.origin)) return emptyList()
        val exit = exitPoint(HUB_BOUNDS, ray) ?: return emptyList()
        val origin = doubleArrayOf(ray.origin.x, ray.origin.y, ray.origin.z)
        val direction = doubleArrayOf(ray.direction.x, ray.direction.y, ray.direction.z)
        val end = doubleArrayOf(exit.x, exit.y, exit.z)
        val axis = (0..2).filter { abs(end[it] - origin[it]) > 0.9 }.minByOrNull { abs(end[it] - origin[it]) } ?: return emptyList()
        if (abs(direction[axis]) < EPSILON) return emptyList()

        data class Candidate(val block: BlockPos, val score: Double)
        val candidates = LinkedHashMap<BlockPos, Candidate>()
        val steps = abs(end[axis] - origin[axis]).toInt()
        for (i in 1..steps) {
            val value = origin[axis] + i * sign(direction[axis])
            val t = (value - origin[axis]) / direction[axis]
            val point = ray.origin.add(ray.direction.scale(t))
            val block = BlockPos(floor(point.x).toInt(), floor(point.y).toInt(), floor(point.z).toInt())
            val distance = point.distanceTo(ray.origin)
            if (distance.toInt() !in range || !inHub(block) || !isValid(block)) continue
            val score = distanceToRay(ray, Vec3(block.x + 0.5, block.y + 0.5, block.z + 0.5)) * SCORE_SCALE / distance
            candidates[block] = Candidate(block, score)
        }
        val best = candidates.values.minOfOrNull { it.score } ?: return emptyList()
        return candidates.values.filter { abs(it.score - best) <= SCORE_TIE }.map { it.block }
    }

    private fun findLine(): List<Vec3>? {
        var best: List<Vec3>? = null
        var bestScore = Double.MAX_VALUE
        for (start in points) {
            val line = extend(start) ?: continue
            val score = lineScore(line)
            if (score < bestScore) {
                bestScore = score
                best = line
            }
        }
        return best
    }

    private fun extend(start: Vec3): List<Vec3>? {
        val line = mutableListOf(start)
        val visited = hashSetOf(start)
        while (line.size < SHAFT_LENGTH) {
            val first = line.first()
            val second = if (line.size > 1) line[1] else first
            val next = closestCollinear(line.last(), first, second, visited) ?: return null
            line += next
            visited += next
        }
        return line
    }

    private fun closestCollinear(origin: Vec3, first: Vec3, second: Vec3, visited: Set<Vec3>): Vec3? {
        val ab = second.subtract(first)
        var closest: Vec3? = null
        var closestSq = TOLERANCE * TOLERANCE
        for (point in points) {
            if (point in visited) continue
            val distanceSq = origin.distanceToSqr(point)
            if (distanceSq > closestSq || (closest != null && distanceSq == closestSq)) continue
            if (ab.cross(point.subtract(first)).lengthSqr() >= EPSILON) continue
            closest = point
            closestSq = distanceSq
        }
        return closest
    }

    private fun lineScore(line: List<Vec3>): Double {
        val origin = line.first()
        val direction = line.last().subtract(origin).normalize()
        return line.sumOf { point ->
            val projection = direction.dot(point.subtract(origin))
            point.distanceTo(origin.add(direction.scale(projection)))
        }
    }

    private fun neighbours(origin: Vec3): Int =
        points.count { it != origin && it.distanceToSqr(origin) <= TOLERANCE * TOLERANCE }

    private fun exitPoint(box: AABB, ray: Ray): Vec3? {
        val min = doubleArrayOf(box.minX, box.minY, box.minZ)
        val max = doubleArrayOf(box.maxX, box.maxY, box.maxZ)
        val origin = doubleArrayOf(ray.origin.x, ray.origin.y, ray.origin.z)
        val direction = doubleArrayOf(ray.direction.x, ray.direction.y, ray.direction.z)
        var near = -Double.MAX_VALUE
        var far = Double.MAX_VALUE
        for (i in 0..2) {
            if (abs(direction[i]) < 1e-12) {
                if (origin[i] < min[i] || origin[i] > max[i]) return null
                continue
            }
            val t1 = (min[i] - origin[i]) / direction[i]
            val t2 = (max[i] - origin[i]) / direction[i]
            near = max(near, min(t1, t2))
            far = min(far, max(t1, t2))
            if (near > far) return null
        }
        return ray.origin.add(ray.direction.scale(far))
    }

    private fun distanceToRay(ray: Ray, point: Vec3): Double {
        val along = point.subtract(ray.origin).dot(ray.direction)
        if (along < 0) return Double.MAX_VALUE
        return point.distanceTo(ray.origin.add(ray.direction.scale(along)))
    }

    companion object {
        private val HUB_BOUNDS = AABB(-283.0, 51.0, -208.0, 175.0, 110.0, 208.0)

        fun inHub(block: BlockPos) = inside(HUB_BOUNDS, Vec3(block.x.toDouble(), block.y.toDouble(), block.z.toDouble()))

        private fun inside(box: AABB, point: Vec3) =
            point.x > box.minX && point.x <= box.maxX && point.y > box.minY && point.y <= box.maxY &&
                point.z > box.minZ && point.z <= box.maxZ

        private const val SHAFT_LENGTH = 20
        private const val TOLERANCE = 0.12
        private const val NEAR_TIP = 4
        private const val NEAR_BASE = 2
        private const val EPSILON = 1e-6
        private const val ARROW_HEIGHT = 1.5
        private const val SCORE_SCALE = 500_000.0
        private const val SCORE_TIE = 1e-6
        private const val STALE_MS = 3000L
        private const val MAX_POINTS = 400
        private const val RECENT_ARROW_MS = 18_000L
    }
}
