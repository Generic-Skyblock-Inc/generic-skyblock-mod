package dev.gsm.features.dungeons

import dev.gsm.util.stripFormatting
import net.minecraft.core.BlockPos
import net.minecraft.world.phys.AABB

internal data class GoldorWaypoint(val section: Int, val kind: GoldorTaskKind, val position: BlockPos) {
    val labelArea: AABB = AABB(position).inflate(LABEL_RANGE)

    companion object {
        private const val LABEL_RANGE = 2.5
    }
}

internal enum class GoldorLabelState { PENDING, DONE }

internal object GoldorWaypoints {
    private const val ATTRIBUTION_RANGE_SQ = 36.0

    val all = listOf(
        terminal(1, 111, 113, 73), terminal(1, 111, 119, 79), terminal(1, 89, 112, 92), terminal(1, 89, 122, 101),
        lever(1, 106, 124, 113), lever(1, 94, 124, 113), device(1, 110, 119, 93),
        terminal(2, 68, 109, 121), terminal(2, 59, 120, 122), terminal(2, 47, 109, 121), terminal(2, 40, 124, 122),
        terminal(2, 39, 108, 143), lever(2, 23, 132, 138), lever(2, 27, 124, 127), device(2, 60, 131, 142),
        terminal(3, -3, 109, 112), terminal(3, -3, 119, 93), terminal(3, 19, 123, 93), terminal(3, -3, 109, 77),
        lever(3, 14, 122, 55), lever(3, 2, 122, 55), device(3, -2, 119, 77),
        terminal(4, 41, 109, 29), terminal(4, 44, 121, 29), terminal(4, 67, 109, 29), terminal(4, 72, 115, 48),
        lever(4, 84, 121, 34), lever(4, 86, 128, 46), device(4, 63, 126, 35),
    )

    private val pendingLabels = mapOf(
        "Inactive Terminal" to GoldorTaskKind.TERMINAL,
        "Inactive" to GoldorTaskKind.DEVICE,
        "Not Activated" to GoldorTaskKind.LEVER,
    )
    private val doneLabels = mapOf(
        "Terminal Active" to GoldorTaskKind.TERMINAL,
        "Active" to GoldorTaskKind.DEVICE,
        "Activated" to GoldorTaskKind.LEVER,
    )

    fun isHypixelLabel(name: String): Boolean = stripFormatting(name).trim() in pendingLabels

    fun labelState(kind: GoldorTaskKind, name: String): GoldorLabelState? {
        val label = stripFormatting(name).trim()
        return when (kind) {
            pendingLabels[label] -> GoldorLabelState.PENDING
            doneLabels[label] -> GoldorLabelState.DONE
            else -> null
        }
    }

    fun nearest(candidates: List<GoldorWaypoint>, x: Double, y: Double, z: Double): GoldorWaypoint? =
        candidates.map { it to it.position.distToCenterSqr(x, y, z) }
            .filter { it.second <= ATTRIBUTION_RANGE_SQ }
            .minByOrNull { it.second }?.first

    private fun terminal(section: Int, x: Int, y: Int, z: Int) = GoldorWaypoint(section, GoldorTaskKind.TERMINAL, BlockPos(x, y, z))
    private fun lever(section: Int, x: Int, y: Int, z: Int) = GoldorWaypoint(section, GoldorTaskKind.LEVER, BlockPos(x, y, z))
    private fun device(section: Int, x: Int, y: Int, z: Int) = GoldorWaypoint(section, GoldorTaskKind.DEVICE, BlockPos(x, y, z))
}

internal class GoldorWaypointTracker {
    private val done = mutableSetOf<GoldorWaypoint>()

    fun pending(section: Int): List<GoldorWaypoint> = GoldorWaypoints.all.filter { it.section == section && it !in done }

    fun observeLabels(waypoint: GoldorWaypoint, names: List<String>) {
        val states = names.mapNotNull { GoldorWaypoints.labelState(waypoint.kind, it) }
        when {
            GoldorLabelState.PENDING in states -> done.remove(waypoint)
            GoldorLabelState.DONE in states -> done.add(waypoint)
        }
    }

    fun completed(section: Int, kind: GoldorTaskKind, x: Double?, y: Double?, z: Double?) {
        val candidates = pending(section).filter { it.kind == kind }
        val waypoint = when {
            kind == GoldorTaskKind.DEVICE -> candidates.singleOrNull()
            x != null && y != null && z != null -> GoldorWaypoints.nearest(candidates, x, y, z)
            else -> null
        } ?: return
        done.add(waypoint)
    }

    fun clear() = done.clear()
}
