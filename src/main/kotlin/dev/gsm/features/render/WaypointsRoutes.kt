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
    private val lastReached = HashMap<Key, Int>()

    fun view(group: WaypointGroup, x: Double, y: Double, z: Double): RouteView? {
        val points = group.shownWaypoints
        if (points.isEmpty()) return null
        val index = indexIn(points, group, x, y, z)
        return RouteView(stop(points[index]), if (points.size > 1) stop(points[(index + 1) % points.size]) else null)
    }

    fun advanceIfReached(group: WaypointGroup, x: Double, y: Double, z: Double, reach: Double): Boolean {
        val points = group.shownWaypoints
        if (points.size < 2) return false
        val index = indexIn(points, group, x, y, z)
        val key = key(group)
        if (!reaches(points[index].value, x, y, z, reach)) {
            lastReached.remove(key)
            return false
        }
        val last = lastReached[key]?.let(group.waypoints::getOrNull)
        if (last != null && reaches(last, x, y, z, reach)) return false
        lastReached[key] = points[index].index
        progress[key] = points[(index + 1) % points.size].index
        return true
    }

    private fun reaches(point: SavedWaypoint, x: Double, y: Double, z: Double, reach: Double): Boolean {
        val arrival = maxOf(reach, point.radius.toDouble())
        return distanceSquared(point, x, y, z) <= arrival * arrival
    }

    fun step(group: WaypointGroup, step: RouteStep, x: Double, y: Double, z: Double): RouteStop? {
        val points = group.shownWaypoints
        if (points.isEmpty()) return null
        val index = when (step) {
            RouteStep.NEXT -> (indexIn(points, group, x, y, z) + 1) % points.size
            RouteStep.PREVIOUS -> (indexIn(points, group, x, y, z) - 1 + points.size) % points.size
            RouteStep.NEAREST -> nearestIndex(points, x, y, z)
        }
        progress[key(group)] = points[index].index
        return stop(points[index])
    }

    fun forget(group: WaypointGroup) {
        progress.remove(key(group))
        lastReached.remove(key(group))
    }

    fun reset() {
        progress.clear()
        lastReached.clear()
    }

    private fun indexIn(points: List<IndexedValue<SavedWaypoint>>, group: WaypointGroup, x: Double, y: Double, z: Double): Int {
        val known = progress[key(group)]?.let { at -> points.indexOfFirst { it.index == at } }?.takeIf { it >= 0 }
        return known ?: nearestIndex(points, x, y, z).also { progress[key(group)] = points[it].index }
    }

    private fun stop(point: IndexedValue<SavedWaypoint>) = RouteStop(point.index, point.value)

    private fun key(group: WaypointGroup) = Key(group.island, group.name.lowercase())

    companion object {
        fun nearestIndex(points: List<IndexedValue<SavedWaypoint>>, x: Double, y: Double, z: Double): Int =
            points.indices.minBy { distanceSquared(points[it].value, x, y, z) }

        fun distanceSquared(point: SavedWaypoint, x: Double, y: Double, z: Double): Double {
            val dx = point.x + 0.5 - x
            val dy = point.y + 0.5 - y
            val dz = point.z + 0.5 - z
            return dx * dx + dy * dy + dz * dz
        }
    }
}
