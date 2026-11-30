package dev.gsm.features.dungeons.pathfinding

import java.util.PriorityQueue
import kotlin.math.max
import kotlin.math.sqrt

internal data class WalkTarget(val x: Double, val y: Double, val z: Double, val reach: Double)

internal class WalkPath(val nodes: List<GridPos>, val reachesTarget: Boolean) {
    fun corners(): List<GridPos> {
        if (nodes.size < 3) return nodes
        val kept = mutableListOf(nodes.first())
        for (index in 1 until nodes.lastIndex) {
            val previous = nodes[index - 1]
            val current = nodes[index]
            val next = nodes[index + 1]
            val sameDirection = current.x - previous.x == next.x - current.x &&
                current.y - previous.y == next.y - current.y &&
                current.z - previous.z == next.z - current.z
            if (!sameDirection) kept.add(current)
        }
        kept.add(nodes.last())
        return kept
    }
}

internal object WalkPathfinder {
    const val MAX_DROP = 3
    private const val EYE_HEIGHT = 1.62
    private const val STRAIGHT_COST = 1.0
    private const val DIAGONAL_COST = 1.4142135623730951
    private const val JUMP_COST = 0.6
    private const val DROP_COST_PER_BLOCK = 0.4
    private const val CLIMB_COST = 1.2
    private val directions = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 1 to 1, 1 to -1, -1 to 1, -1 to -1)

    private class Node(val pos: GridPos, var cost: Double, var parent: Node?) {
        var closed = false
    }

    private class OpenEntry(val node: Node, val cost: Double, val estimate: Double)

    fun standable(grid: WalkGrid, x: Int, y: Int, z: Int): Boolean {
        val feet = grid[x, y, z]
        if (!feet.holdsFeet || !grid[x, y + 1, z].passable) return false
        return when (feet) {
            BlockKind.LOW_FLOOR -> grid[x, y + 2, z].passable
            BlockKind.CLIMB -> true
            else -> grid[x, y - 1, z] == BlockKind.FLOOR
        }
    }

    fun findStart(grid: WalkGrid, x: Int, y: Int, z: Int): GridPos? =
        (sequenceOf(y, y + 1) + (y - 1 downTo y - MAX_DROP - 1).asSequence())
            .firstOrNull { standable(grid, x, it, z) }?.let { GridPos(x, it, z) }

    fun find(grid: WalkGrid, start: GridPos, target: WalkTarget, maxExpanded: Int): WalkPath? =
        find(grid, start, target, maxExpanded) {}

    fun find(grid: WalkGrid, start: GridPos, target: WalkTarget, maxExpanded: Int, checkCanceled: () -> Unit): WalkPath? {
        if (!standable(grid, start.x, start.y, start.z)) return null
        val startNode = Node(start, 0.0, null)
        val nodes = hashMapOf(start to startNode)
        val open = PriorityQueue<OpenEntry>(compareBy { it.estimate })
        open.add(OpenEntry(startNode, 0.0, estimate(start, target)))
        var closest = startNode
        var closestDistance = distance(start, target)
        var expanded = 0
        while (open.isNotEmpty() && expanded < maxExpanded) {
            checkCanceled()
            val entry = open.poll()
            val node = entry.node
            if (node.closed || entry.cost > node.cost) continue
            node.closed = true
            expanded++
            val remaining = distance(node.pos, target)
            if (remaining <= target.reach) return WalkPath(trace(node), reachesTarget = true)
            if (remaining < closestDistance) {
                closest = node
                closestDistance = remaining
            }
            forEachMove(grid, node.pos) { next, stepCost ->
                val cost = node.cost + stepCost
                val known = nodes[next]
                if (known == null) {
                    val created = Node(next, cost, node)
                    nodes[next] = created
                    open.add(OpenEntry(created, cost, cost + estimate(next, target)))
                } else if (!known.closed && cost < known.cost) {
                    known.cost = cost
                    known.parent = node
                    open.add(OpenEntry(known, cost, cost + estimate(next, target)))
                }
            }
        }
        return if (closest === startNode) null else WalkPath(trace(closest), reachesTarget = false)
    }

    private inline fun forEachMove(grid: WalkGrid, from: GridPos, emit: (GridPos, Double) -> Unit) {
        val x = from.x
        val y = from.y
        val z = from.z
        for ((dx, dz) in directions) {
            val nx = x + dx
            val nz = z + dz
            if (dx != 0 && dz != 0) {
                if (clear(grid, nx, y, z) && clear(grid, x, y, nz) && standable(grid, nx, y, nz)) {
                    emit(GridPos(nx, y, nz), DIAGONAL_COST)
                }
                continue
            }
            when {
                standable(grid, nx, y, nz) -> emit(GridPos(nx, y, nz), STRAIGHT_COST)
                grid[x, y + 2, z].passable && standable(grid, nx, y + 1, nz) ->
                    emit(GridPos(nx, y + 1, nz), STRAIGHT_COST + JUMP_COST)
                clear(grid, nx, y, nz) -> landing(grid, nx, y, nz)?.let { landingY ->
                    emit(GridPos(nx, landingY, nz), STRAIGHT_COST + DROP_COST_PER_BLOCK * (y - landingY))
                }
            }
        }
        if (grid[x, y, z] == BlockKind.CLIMB) {
            if (grid[x, y + 1, z] == BlockKind.CLIMB && grid[x, y + 2, z].passable) emit(GridPos(x, y + 1, z), CLIMB_COST)
            if (grid[x, y - 1, z] == BlockKind.CLIMB) emit(GridPos(x, y - 1, z), CLIMB_COST)
        }
    }

    private fun landing(grid: WalkGrid, x: Int, y: Int, z: Int): Int? {
        for (depth in 1..MAX_DROP) {
            val landingY = y - depth
            if (standable(grid, x, landingY, z)) return landingY
            if (!grid[x, landingY, z].passable) return null
        }
        return null
    }

    private fun clear(grid: WalkGrid, x: Int, y: Int, z: Int): Boolean {
        val feet = grid[x, y, z]
        return feet.holdsFeet && grid[x, y + 1, z].passable &&
            (feet != BlockKind.LOW_FLOOR || grid[x, y + 2, z].passable)
    }

    private fun distance(pos: GridPos, target: WalkTarget): Double {
        val dx = pos.x + 0.5 - target.x
        val dy = pos.y + EYE_HEIGHT - target.y
        val dz = pos.z + 0.5 - target.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun estimate(pos: GridPos, target: WalkTarget): Double {
        val dx = pos.x + 0.5 - target.x
        val dz = pos.z + 0.5 - target.z
        return max(0.0, sqrt(dx * dx + dz * dz) - target.reach)
    }

    private fun trace(end: Node): List<GridPos> {
        val path = ArrayDeque<GridPos>()
        var node: Node? = end
        while (node != null) {
            path.addFirst(node.pos)
            node = node.parent
        }
        return path.toList()
    }
}
