package dev.gsm.features.general.navigation

import kotlin.math.min
import kotlin.math.sqrt

internal data class PlannedRoute(
    val stops: List<GraphVec>,
    val breaks: BooleanArray,
    val goalNode: IslandGraphNode?,
    val estimatedDistance: Double,
    val warpSuggestion: WarpSuggestion? = null,
)

internal data class WarpSuggestion(val command: String, val remainingDistance: Double)

internal object RouteOptimizer {
    private const val START_CANDIDATE_COUNT = 10
    private const val START_CANDIDATE_RADIUS_SQ = 28.0 * 28.0
    private const val EDGE_ATTACH_RADIUS_SQ = 12.0 * 12.0
    private const val GOAL_CANDIDATE_COUNT = 6
    private const val GOAL_CANDIDATE_RADIUS_SQ = 18.0 * 18.0
    private const val START_OCCLUSION_PENALTY = 32.0
    private const val GOAL_OCCLUSION_PENALTY = 28.0
    private const val MIN_WARP_ROUTE_DIST = 85.0
    private const val MIN_WARP_SAVINGS = 50.0

    fun planRoute(
        graph: IslandGraph?,
        playerPos: GraphVec,
        targetPos: GraphVec,
        explicitGoalNodes: List<IslandGraphNode> = emptyList(),
        probe: WalkProbe = NoOpWalkProbe,
        profile: MovementProfile = MovementProfile.DEFAULT,
        checkWarps: Boolean = true,
    ): PlannedRoute {
        if (graph == null || graph.count == 0) return direct(playerPos, targetPos, null)

        val playerEye = GraphVec(playerPos.x + 0.5, playerPos.y + 0.5, playerPos.z + 0.5)
        val startSeeds = buildStartSeeds(graph, playerPos, playerEye, probe, profile)
        val goalSeeds = buildGoalSeeds(graph, targetPos, explicitGoalNodes, probe, profile)
        val graphPath = IslandGraphPathfinder.shortestPathSeeded(graph, startSeeds, goalSeeds)
        if (graphPath == null || graphPath.nodes.isEmpty()) return direct(playerPos, targetPos, explicitGoalNodes.firstOrNull())

        val winningFirstIdx = graph.indexOf(graphPath.nodes.first().id)
        val attachment = startSeeds.firstOrNull { it.nodeIndex == winningFirstIdx && it.attachmentPoint != null }?.attachmentPoint
        val nodes = trimBacktrackingPrefix(graph, graphPath.nodes, playerPos, playerEye, probe, attachment != null)

        val stops = ArrayList<GraphVec>(nodes.size + 2)
        val breaks = ArrayList<Boolean>(nodes.size + 2)
        if (attachment != null && attachment.distanceSq(nodes.first().position) > 1.0) {
            stops.add(attachment)
            breaks.add(false)
        }
        for (i in nodes.indices) {
            stops.add(nodes[i].position)
            if (i == nodes.lastIndex) break
            val from = graph.indexOf(nodes[i].id)
            val to = graph.indexOf(nodes[i + 1].id)
            breaks.add(from >= 0 && to >= 0 && graph.isTeleportBetween(from, to))
        }
        if (stops.last().distanceSq(targetPos) > 1.0) {
            stops.add(targetPos)
            breaks.add(false)
        }

        val distance = walkLength(playerPos, stops)
        val warp = if (checkWarps) suggestBetterWarp(graph, goalSeeds, targetPos, distance) else null
        return PlannedRoute(stops, breaks.toBooleanArray(), graphPath.goal, distance, warp)
    }

    private fun direct(playerPos: GraphVec, targetPos: GraphVec, goal: IslandGraphNode?) =
        PlannedRoute(listOf(targetPos), BooleanArray(0), goal, playerPos.distance(targetPos))

    private fun walkLength(start: GraphVec, stops: List<GraphVec>): Double {
        var total = start.distance(stops.first())
        for (i in 0 until stops.lastIndex) total += stops[i].distance(stops[i + 1])
        return total
    }

    fun suggestBetterWarp(
        graph: IslandGraph,
        goalSeeds: List<GoalSeed>,
        targetPos: GraphVec,
        currentDistance: Double,
    ): WarpSuggestion? {
        if (currentDistance < MIN_WARP_ROUTE_DIST || graph.warpNodes.isEmpty() || goalSeeds.isEmpty()) return null
        val maxAllowed = currentDistance - MIN_WARP_SAVINGS
        var best: WarpSuggestion? = null
        for (warp in graph.warpNodes) {
            val command = warp.cleanName ?: continue
            if (warp.position.distance(targetPos) * graph.heuristicScale >= maxAllowed) continue
            val warpIdx = graph.indexOf(warp.id)
            if (warpIdx < 0) continue
            val path = IslandGraphPathfinder.shortestPathSeeded(graph, listOf(StartSeed(warpIdx, 0.0)), goalSeeds) ?: continue
            val remaining = path.distance
            if (remaining <= maxAllowed && (best == null || remaining < best.remainingDistance)) {
                best = WarpSuggestion(command, remaining)
            }
        }
        return best
    }

    private fun buildStartSeeds(
        graph: IslandGraph,
        playerPos: GraphVec,
        playerEye: GraphVec,
        probe: WalkProbe,
        profile: MovementProfile,
    ): List<StartSeed> {
        val candidates = graph.nearestIndices(playerPos, START_CANDIDATE_COUNT, START_CANDIDATE_RADIUS_SQ)
        if (candidates.isEmpty()) {
            val fallback = graph.nearestIndex(playerPos)
            return if (fallback >= 0) listOf(StartSeed(fallback, 0.0)) else emptyList()
        }
        val seeds = ArrayList<StartSeed>(candidates.size + 4)
        for (idx in candidates) {
            val pos = graph.nodeAt(idx).position
            val dist = playerPos.distance(pos)
            val vPen = verticalPenalty(pos.y - playerPos.y, profile)
            val occ = if (probe.canSee(playerEye, pos.addHalf())) 0.0 else START_OCCLUSION_PENALTY
            seeds.add(StartSeed(idx, dist + vPen + occ))
        }
        val projections = graph.nearestEdgeProjections(playerPos, EDGE_ATTACH_RADIUS_SQ)
        for (proj in projections) {
            if (!probe.canSee(playerEye, proj.projected.addHalf())) continue
            val distToProj = sqrt(proj.distanceSq)
            val vPen = verticalPenalty(proj.projected.y - playerPos.y, profile)
            val cost = distToProj + vPen + proj.weightToEnd
            val existingIdx = seeds.indexOfFirst { it.nodeIndex == proj.toIndex }
            if (existingIdx < 0 || cost < seeds[existingIdx].initialCost) {
                val seed = StartSeed(proj.toIndex, cost, proj.projected)
                if (existingIdx >= 0) seeds[existingIdx] = seed else seeds.add(seed)
            }
        }
        return seeds
    }

    private fun buildGoalSeeds(
        graph: IslandGraph,
        targetPos: GraphVec,
        explicitGoals: List<IslandGraphNode>,
        probe: WalkProbe,
        profile: MovementProfile,
    ): List<GoalSeed> {
        if (explicitGoals.isNotEmpty()) {
            return explicitGoals.mapNotNull { node ->
                graph.indexOf(node.id).takeIf { it >= 0 }?.let { GoalSeed(it, 0.0) }
            }
        }
        val candidates = graph.nearestIndices(targetPos, GOAL_CANDIDATE_COUNT, GOAL_CANDIDATE_RADIUS_SQ)
        if (candidates.isEmpty()) {
            val fallback = graph.nearestIndex(targetPos)
            return if (fallback >= 0) listOf(GoalSeed(fallback, 0.0)) else emptyList()
        }
        val targetEye = GraphVec(targetPos.x + 0.5, targetPos.y + 1.2, targetPos.z + 0.5)
        return candidates.map { idx ->
            val pos = graph.nodeAt(idx).position
            val dist = pos.distance(targetPos)
            val vPen = verticalPenalty(targetPos.y - pos.y, profile)
            val occ = if (probe.canSee(pos.addHalf(), targetEye)) 0.0 else GOAL_OCCLUSION_PENALTY
            GoalSeed(idx, dist + vPen + occ)
        }
    }

    private fun trimBacktrackingPrefix(
        graph: IslandGraph,
        nodes: List<IslandGraphNode>,
        playerPos: GraphVec,
        playerEye: GraphVec,
        probe: WalkProbe,
        hasAttachment: Boolean,
    ): List<IslandGraphNode> {
        if (hasAttachment || nodes.size < 2) return nodes
        var startIdx = 0
        val maxSkip = min(nodes.lastIndex, 2)
        while (startIdx < maxSkip) {
            val cur = nodes[startIdx]
            val next = nodes[startIdx + 1]
            val uIdx = graph.indexOf(cur.id)
            val vIdx = graph.indexOf(next.id)
            if (uIdx >= 0 && vIdx >= 0 && graph.isTeleportBetween(uIdx, vIdx)) break
            val edgeW = if (uIdx >= 0 && vIdx >= 0) graph.edgeWeightBetween(uIdx, vIdx) else -1.0
            if (edgeW < 0.0) break
            val direct = playerPos.distance(next.position)
            val around = playerPos.distance(cur.position) + edgeW
            if (direct < around && probe.canSee(playerEye, next.position.addHalf())) {
                startIdx++
            } else {
                break
            }
        }
        return if (startIdx == 0) nodes else nodes.subList(startIdx, nodes.size)
    }

    private fun verticalPenalty(dy: Double, profile: MovementProfile): Double {
        val jumpReach = profile.jumpPeakHeight + 0.25
        val dropReach = profile.maxSafeDrop + 0.5
        return when {
            dy > jumpReach -> (dy - jumpReach) * 4.5
            dy < -dropReach -> (-dropReach - dy) * 2.0
            else -> 0.0
        }
    }
}
