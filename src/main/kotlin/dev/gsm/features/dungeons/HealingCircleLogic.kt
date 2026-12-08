package dev.gsm.features.dungeons

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sqrt

internal object HealingCircleLogic {
    const val RADIUS = 6.0
    private const val RADIUS_TOLERANCE = 1.0
    private const val EDGE_TOLERANCE = 0.5
    private const val MIN_ON_EDGE = 0.75
    private const val MIN_FIT_POINTS = 12
    private const val LOCK_POINTS = 25
    private const val POINT_LIFETIME_MS = 10_000L
    private const val GRACE_MS = 1_000L
    private const val MIN_POINTS_PER_SECOND = 10

    data class Point(val x: Double, val z: Double, val atMs: Long)
    data class Center(val x: Double, val z: Double)
    data class Circle(val x: Double, val y: Double, val z: Double)

    fun isCircleHeight(y: Double): Boolean = y == floor(y)

    fun fit(points: List<Point>): Center? {
        if (points.size < MIN_FIT_POINTS) return null
        val meanX = points.sumOf { it.x } / points.size
        val meanZ = points.sumOf { it.z } / points.size
        var xx = 0.0
        var xz = 0.0
        var zz = 0.0
        var xr = 0.0
        var zr = 0.0
        var r = 0.0
        for (point in points) {
            val x = point.x - meanX
            val z = point.z - meanZ
            val squared = x * x + z * z
            xx += x * x
            xz += x * z
            zz += z * z
            xr += x * squared
            zr += z * squared
            r += squared
        }
        val determinant = xx * zz - xz * xz
        if (abs(determinant) < 1e-9) return null
        val offsetX = (xr * zz - zr * xz) / (2 * determinant)
        val offsetZ = (zr * xx - xr * xz) / (2 * determinant)
        val radius = sqrt(offsetX * offsetX + offsetZ * offsetZ + r / points.size)
        if (abs(radius - RADIUS) > RADIUS_TOLERANCE) return null
        val center = Center(meanX + offsetX, meanZ + offsetZ)
        val onEdge = points.count { abs(hypot(it.x - center.x, it.z - center.z) - RADIUS) <= EDGE_TOLERANCE }
        return center.takeIf { onEdge >= points.size * MIN_ON_EDGE }
    }

    private class Cluster(val y: Double, val createdAtMs: Long) {
        val points = ArrayDeque<Point>()
        var locked: Center? = null

        fun accepts(x: Double, z: Double): Boolean {
            val center = locked
            if (center != null) return hypot(x - center.x, z - center.z) < RADIUS + 1
            val meanX = points.sumOf { it.x } / points.size
            val meanZ = points.sumOf { it.z } / points.size
            return hypot(x - meanX, z - meanZ) < RADIUS * 2 + 2
        }

        fun prune(now: Long) {
            while (points.isNotEmpty() && now - points.first().atMs > POINT_LIFETIME_MS) points.removeFirst()
        }

        fun alive(now: Long): Boolean =
            now - createdAtMs <= GRACE_MS || points.count { now - it.atMs < GRACE_MS } >= MIN_POINTS_PER_SECOND

        fun center(): Center? {
            locked?.let { return it }
            val center = fit(points) ?: return null
            if (points.size >= LOCK_POINTS) locked = center
            return center
        }
    }

    class Tracker {
        private val clusters = mutableListOf<Cluster>()

        fun add(x: Double, y: Double, z: Double, now: Long) {
            val cluster = clusters.firstOrNull { it.accepts(x, z) } ?: Cluster(y, now).also(clusters::add)
            cluster.points.addLast(Point(x, z, now))
        }

        fun circles(now: Long): List<Circle> {
            clusters.forEach { it.prune(now) }
            clusters.removeIf { it.points.isEmpty() || !it.alive(now) }
            return clusters.mapNotNull { cluster -> cluster.center()?.let { Circle(it.x, cluster.y, it.z) } }
        }

        fun clear() = clusters.clear()
    }
}
