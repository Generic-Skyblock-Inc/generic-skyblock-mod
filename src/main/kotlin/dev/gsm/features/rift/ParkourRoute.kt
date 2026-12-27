package dev.gsm.features.rift

import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.features.general.navigation.GraphVec
import dev.gsm.features.general.navigation.LevelWalkProbe
import dev.gsm.features.general.navigation.WalkLead
import dev.gsm.features.general.navigation.hasFooting
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.util.ColorUtil
import dev.gsm.util.GizmoDepth
import dev.gsm.util.WaypointMarks
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import kotlin.math.sqrt

internal class ParkourRoute(
    val points: List<Position>,
    private val detectionRange: Double,
    private val inOrder: Boolean,
) {
    var reached = -1
        private set

    val finished: Boolean get() = points.isNotEmpty() && reached == points.lastIndex

    fun update(x: Double, y: Double, z: Double): Boolean {
        val next = (minOf(points.lastIndex, reached + WINDOW) downTo reached + 1).firstOrNull { near(it, x, y, z) }
            ?: lostAt(x, y, z) ?: return false
        if (next == reached) return false
        reached = next
        return true
    }

    private fun near(index: Int, x: Double, y: Double, z: Double): Boolean =
        offLeg(index, index, x, y, z) <= detectionRange

    private fun lostAt(x: Double, y: Double, z: Double): Int? {
        if (reached < 0) return if (inOrder) null else points.indices.firstOrNull { near(it, x, y, z) }
        if (finished || offLeg(reached, reached + 1, x, y, z) < LOST_DISTANCE) return null
        return (if (inOrder) reached else points.lastIndex).downTo(0).firstOrNull { near(it, x, y, z) }
    }

    private fun offLeg(from: Int, to: Int, x: Double, y: Double, z: Double): Double {
        val a = points[from]
        val dx = (points[to].x - a.x).toDouble()
        val dy = (points[to].y - a.y).toDouble()
        val dz = (points[to].z - a.z).toDouble()
        val px = x - a.x - 0.5
        val py = y - a.y - 1.0
        val pz = z - a.z - 0.5
        val span = dx * dx + dy * dy + dz * dz
        val t = if (span == 0.0) 0.0 else ((px * dx + py * dy + pz * dz) / span).coerceIn(0.0, 1.0)
        val ox = px - dx * t
        val oy = py - dy * t
        val oz = pz - dz * t
        return sqrt(ox * ox + oy * oy + oz * oz)
    }

    fun upcoming(lookAhead: Int): List<Position> = points.drop(reached + 1).take(lookAhead.coerceAtLeast(1))

    fun reset() {
        reached = -1
    }

    private companion object {
        const val WINDOW = 3
        const val LOST_DISTANCE = 8.0
    }
}

internal class ParkourGuide(private val level: ClientLevel, private val route: ParkourRoute) {
    private val stops = route.points.map { GraphVec(it.x.toDouble(), it.y + 2.0, it.z.toDouble()) }
    private var lead: WalkLead? = null
    private var heldUntil = 0L

    val finished: Boolean get() = route.finished

    fun reset() {
        route.reset()
        lead = null
        heldUntil = nowMs() + TELEPORT_MS
    }

    fun update(player: LocalPlayer) {
        val before = route.reached
        if (player.hasFooting && nowMs() >= heldUntil) route.update(player.x, player.y, player.z)
        if (finished) return
        val next = route.reached + 1
        val created = lead == null
        val current = lead ?: WalkLead(LevelWalkProbe(level), player, stops, everyStop = true).also { lead = it }
        if (route.reached < before || created && next > 0) current.restart(player, next)
        current.update(player, next)
    }

    fun render(event: WorldRenderEvent, lookAhead: Int, color: Int) {
        val next = route.upcoming(lookAhead).ifEmpty { return }
        val fill = ColorUtil.withAlpha(color, 0x40)
        WorldRenderUtil.drawGizmos(event.context) {
            for (point in next.drop(1)) WorldRenderUtil.emitBlockBox(this, point.x, point.y, point.z, color, fill)
        }
        WorldRenderUtil.drawGizmos(event.context, GizmoDepth.THROUGH_WALLS) {
            WorldRenderUtil.emitBlockBox(this, next[0].x, next[0].y, next[0].z, color, fill)
        }
        if (route.reached < 0) WaypointMarks.render(event, listOf(WaypointMarks.Mark(next[0], "Start", color)), WaypointMarks.Style.LABEL, beacon = false)
        lead?.render(event, color, LINE_WIDTH, LINE_REACH)
    }

    private companion object {
        const val LINE_WIDTH = 2f
        const val LINE_REACH = 32.0
        const val TELEPORT_MS = 2_000L
    }
}
