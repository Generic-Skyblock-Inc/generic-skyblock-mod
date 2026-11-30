package dev.gsm.features.render

internal enum class RouteStep { NEXT, PREVIOUS, NEAREST }

internal data class RouteStop(val index: Int, val point: SavedWaypoint) {
    val number: Int get() = index + 1

    fun label(fallback: String): String = point.name?.let { "$number. $it" } ?: "$number. $fallback"
}

internal data class RouteView(val current: RouteStop, val next: RouteStop?)

internal class WaypointRoutes {
    private data class Key(val island: String, val name: String)

    private val progress = HashMap<Key, Int>()

    fun view(group: WaypointGroup, x: Double, y: Double, z: Double): RouteView? {
        val points = group.waypoints
        if (points.isEmpty()) return null
        val index = indexOf(group, x, y, z)
        val current = RouteStop(index, points[index])
        val next = if (points.size > 1) (index + 1) % points.size else null
        return RouteView(current, next?.let { RouteStop(it, points[it]) })
    }

    fun advanceIfReached(group: WaypointGroup, x: Double, y: Double, z: Double, reach: Double): Boolean {
        val points = group.waypoints
        if (points.size < 2) return false
        val index = indexOf(group, x, y, z)
        if (distanceSquared(points[index], x, y, z) > reach * reach) return false
        progress[key(group)] = (index + 1) % points.size
        return true
    }

    fun step(group: WaypointGroup, step: RouteStep, x: Double, y: Double, z: Double): RouteStop? {
        val points = group.waypoints
        if (points.isEmpty()) return null
        val index = when (step) {
            RouteStep.NEXT -> (indexOf(group, x, y, z) + 1) % points.size
            RouteStep.PREVIOUS -> (indexOf(group, x, y, z) - 1 + points.size) % points.size
            RouteStep.NEAREST -> nearestIndex(points, x, y, z)
        }
        progress[key(group)] = index
        return RouteStop(index, points[index])
    }

    fun forget(group: WaypointGroup) {
        progress.remove(key(group))
    }

    fun reset() = progress.clear()

    private fun indexOf(group: WaypointGroup, x: Double, y: Double, z: Double): Int {
        val size = group.waypoints.size
        val known = progress[key(group)]?.takeIf { it in 0 until size }
        return known ?: nearestIndex(group.waypoints, x, y, z).also { progress[key(group)] = it }
    }

    private fun key(group: WaypointGroup) = Key(group.island, group.name.lowercase())

    companion object {
        fun nearestIndex(points: List<SavedWaypoint>, x: Double, y: Double, z: Double): Int =
            points.indices.minBy { distanceSquared(points[it], x, y, z) }

        fun distanceSquared(point: SavedWaypoint, x: Double, y: Double, z: Double): Double {
            val dx = point.x + 0.5 - x
            val dy = point.y + 0.5 - y
            val dz = point.z + 0.5 - z
            return dx * dx + dy * dy + dz * dz
        }
    }
}
