package dev.gsm.features.rift

import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.world.phys.Vec3

internal class ParkourRoute(
    val points: List<Position>,
    private val detectionRange: Double,
    private val inOrder: Boolean,
) {
    var reached = -1
        private set

    val finished: Boolean get() = points.isNotEmpty() && reached == points.lastIndex

    fun update(x: Double, y: Double, z: Double): Boolean {
        val last = if (inOrder) minOf(points.lastIndex, reached + IN_ORDER_WINDOW) else points.lastIndex
        val next = (last downTo reached + 1).firstOrNull { index ->
            val point = points[index]
            val dx = point.x + 0.5 - x
            val dy = point.y + 0.5 - y
            val dz = point.z + 0.5 - z
            dx * dx + dy * dy + dz * dz <= detectionRange * detectionRange
        } ?: return false
        reached = next
        return true
    }

    fun upcoming(lookAhead: Int): List<Position> = points.drop(reached + 1).take(lookAhead.coerceAtLeast(1))

    fun reset() {
        reached = -1
    }

    fun render(event: WorldRenderEvent, lookAhead: Int, color: Int) {
        val next = upcoming(lookAhead)
        if (next.isEmpty()) return
        val fill = ColorUtil.withAlpha(color, 0x40)
        val path = buildList {
            points.getOrNull(reached)?.let { add(center(it)) }
            next.forEach { add(center(it)) }
        }
        WorldRenderUtil.drawGizmos(event.context) {
            for (point in next) WorldRenderUtil.emitBlockBox(this, point.x, point.y, point.z, color, fill)
            if (path.size > 1) WorldRenderUtil.emitPolyline(this, path, color)
        }
    }

    private fun center(point: Position) = Vec3(point.x + 0.5, point.y + 0.5, point.z + 0.5)

    private companion object {
        const val IN_ORDER_WINDOW = 3
    }
}
