package dev.gsm.features.general.navigation

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal enum class CellKind {
    OPEN,
    LOW_SOLID,
    CLIMB,
    WATER,
    SOLID,
    TALL_SOLID,
    HAZARD,
    UNLOADED;

    val passable: Boolean get() = this == OPEN || this == CLIMB || this == WATER
    val holdsFeet: Boolean get() = passable || this == LOW_SOLID
    val supportsStanding: Boolean get() = this == SOLID || this == LOW_SOLID || this == CLIMB
}

internal data class MovementProfile(
    val maxJumpBlocks: Int,
    val jumpPeakHeight: Double,
    val canClearFence: Boolean,
    val maxSafeDrop: Int = DEFAULT_MAX_DROP,
) {
    companion object {
        const val BASE_JUMP_VELOCITY = 0.42
        const val JUMP_BOOST_PER_LEVEL = 0.1
        const val FENCE_CLEARANCE_HEIGHT = 1.55
        const val DEFAULT_MAX_DROP = 4

        val DEFAULT = fromJumpVelocity(BASE_JUMP_VELOCITY)

        fun fromJumpBoost(baseJumpStrength: Double = BASE_JUMP_VELOCITY, jumpBoostAmplifier: Int? = null): MovementProfile {
            val base = if (baseJumpStrength.isFinite() && baseJumpStrength > 0.0) baseJumpStrength else BASE_JUMP_VELOCITY
            val bonus = if (jumpBoostAmplifier != null && jumpBoostAmplifier >= 0) {
                (jumpBoostAmplifier + 1) * JUMP_BOOST_PER_LEVEL
            } else 0.0
            return fromJumpVelocity(base + bonus)
        }

        fun fromJumpVelocity(vy0: Double): MovementProfile {
            var y = 0.0
            var vy = vy0.coerceIn(0.1, 1.5)
            var ticks = 0
            while (vy > 0.0 && ticks++ < 64) {
                y += vy
                vy = (vy - 0.08) * 0.98
            }
            return MovementProfile(
                maxJumpBlocks = floor(y).toInt().coerceIn(1, 6),
                jumpPeakHeight = y,
                canClearFence = y >= FENCE_CLEARANCE_HEIGHT,
            )
        }
    }
}

internal interface WalkProbe {
    fun cell(x: Int, y: Int, z: Int): CellKind
    fun canSee(from: GraphVec, to: GraphVec): Boolean
}

internal object NoOpWalkProbe : WalkProbe {
    override fun cell(x: Int, y: Int, z: Int): CellKind = CellKind.UNLOADED
    override fun canSee(from: GraphVec, to: GraphVec): Boolean = true
}

internal data class PlannedRoute(
    val points: List<GraphVec>,
    val hardBreaks: BooleanArray,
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
    private const val MAX_LOOKAHEAD = 6
    private const val MAX_SHORTCUT_DIST_SQ = 24.0 * 24.0
    private const val MAX_BRIDGE_DIST = 40.0
    private const val MAX_BRIDGE_EXPANSIONS = 3_000
    private const val BRIDGE_PAD_XZ = 8
    private const val BRIDGE_PAD_UP = 8
    private const val BRIDGE_PAD_DOWN = 8
    private const val STRING_PULL_MAX_DROP = 3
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
        if (graph == null || graph.count == 0) {
            val bridge = findLocalWalkBridge(probe, playerPos, targetPos, profile)
            val points = bridge?.ifEmpty { null } ?: listOf(targetPos)
            return PlannedRoute(points, BooleanArray(max(0, points.size - 1)), null, polylineLength(playerPos, points, targetPos))
        }

        val playerEye = GraphVec(playerPos.x + 0.5, playerPos.y + 1.62, playerPos.z + 0.5)
        val startSeeds = buildStartSeeds(graph, playerPos, playerEye, probe, profile)
        val goalSeeds = buildGoalSeeds(graph, targetPos, explicitGoalNodes, probe, profile)
        val graphPath = IslandGraphPathfinder.shortestPathSeeded(graph, startSeeds, goalSeeds)

        if (graphPath == null || graphPath.nodes.isEmpty()) {
            val bridge = findLocalWalkBridge(probe, playerPos, targetPos, profile)
            val points = bridge?.ifEmpty { null } ?: listOf(targetPos)
            return PlannedRoute(points, BooleanArray(max(0, points.size - 1)), explicitGoalNodes.firstOrNull(), polylineLength(playerPos, points, targetPos))
        }

        val winningFirstIdx = graph.indexOf(graphPath.nodes.first().id)
        val attachment = startSeeds.firstOrNull { it.nodeIndex == winningFirstIdx && it.attachmentPoint != null }?.attachmentPoint

        val rawPoints = ArrayList<GraphVec>(graphPath.nodes.size + 4)
        val rawBreaks = ArrayList<Boolean>(graphPath.nodes.size + 4)

        val trimmedNodes = trimBacktrackingPrefix(graph, graphPath.nodes, playerPos, playerEye, probe, attachment != null)
        if (attachment != null && attachment.distanceSq(trimmedNodes.first().position) > 1.0) {
            rawPoints.add(attachment)
            rawBreaks.add(false)
        }
        for (i in trimmedNodes.indices) {
            val node = trimmedNodes[i]
            rawPoints.add(node.position)
            if (i < trimmedNodes.lastIndex) {
                val uIdx = graph.indexOf(node.id)
                val vIdx = graph.indexOf(trimmedNodes[i + 1].id)
                rawBreaks.add(uIdx >= 0 && vIdx >= 0 && graph.isTeleportBetween(uIdx, vIdx))
            }
        }

        if (rawPoints.size >= 2 && explicitGoalNodes.isEmpty()) {
            val secondLast = rawPoints[rawPoints.lastIndex - 1]
            val last = rawPoints.last()
            if (!rawBreaks.last() &&
                secondLast.distance(targetPos) < secondLast.distance(last) + last.distance(targetPos) - 0.5 &&
                traceWalkableLine(probe, secondLast, targetPos, profile) != null
            ) {
                rawPoints.removeAt(rawPoints.lastIndex)
                rawBreaks.removeAt(rawBreaks.lastIndex)
            }
        }

        val breakArray = BooleanArray(max(0, rawPoints.size - 1)) { idx -> rawBreaks.getOrElse(idx) { false } }
        val (tightPoints, tightBreaks) = tightenWalkable(rawPoints, breakArray, probe, profile)

        val finalPoints = ArrayList<GraphVec>(tightPoints.size + 12)
        val finalBreaks = ArrayList<Boolean>(tightPoints.size + 12)

        val firstPoint = tightPoints.first()
        if (playerPos.distanceSq(firstPoint) > 9.0 &&
            playerPos.distance(firstPoint) <= MAX_BRIDGE_DIST &&
            traceWalkableLine(probe, playerPos, firstPoint, profile) == null
        ) {
            val startBridge = findLocalWalkBridge(probe, playerPos, firstPoint, profile)
            if (startBridge != null && startBridge.size >= 2) {
                for (i in 0 until startBridge.lastIndex) {
                    finalPoints.add(startBridge[i])
                    finalBreaks.add(false)
                }
            }
        }

        for (i in tightPoints.indices) {
            finalPoints.add(tightPoints[i])
            if (i < tightPoints.lastIndex) finalBreaks.add(tightBreaks[i])
        }

        val lastPoint = finalPoints.last()
        if (lastPoint.distanceSq(targetPos) > 9.0 &&
            lastPoint.distance(targetPos) <= MAX_BRIDGE_DIST &&
            traceWalkableLine(probe, lastPoint, targetPos, profile) == null
        ) {
            val endBridge = findLocalWalkBridge(probe, lastPoint, targetPos, profile)
            if (endBridge != null && endBridge.size >= 2) {
                for (i in 1 until endBridge.size) {
                    finalBreaks.add(false)
                    finalPoints.add(endBridge[i])
                }
            }
        }

        val goalNode = graphPath.goal
        val estDist = polylineLength(playerPos, finalPoints, targetPos)
        val warp = if (checkWarps) suggestBetterWarp(graph, goalSeeds, targetPos, estDist) else null
        val outBreaks = BooleanArray(max(0, finalPoints.size - 1)) { idx -> finalBreaks.getOrElse(idx) { false } }
        return PlannedRoute(finalPoints, outBreaks, goalNode, estDist, warp)
    }

    fun tightenHorizon(
        points: List<GraphVec>,
        breaks: BooleanArray,
        probe: WalkProbe,
        profile: MovementProfile = MovementProfile.DEFAULT,
        startIndex: Int = 0,
        windowSize: Int = Int.MAX_VALUE,
    ): Pair<List<GraphVec>, BooleanArray> {
        if (points.size < 3 || probe === NoOpWalkProbe) return points to breaks
        val clampedStart = startIndex.coerceIn(0, points.lastIndex)
        val clampedEnd = if (windowSize >= points.size - clampedStart) points.lastIndex else min(points.lastIndex, clampedStart + windowSize)
        if (clampedEnd - clampedStart < 2) return points to breaks
        if (clampedStart == 0 && clampedEnd == points.lastIndex) return tightenWalkable(points, breaks, probe, profile)

        val slicePts = points.subList(clampedStart, clampedEnd + 1)
        val sliceBreaks = BooleanArray(clampedEnd - clampedStart) { i -> breaks.getOrElse(clampedStart + i) { false } }
        val (tightSlice, tightSliceBreaks) = tightenWalkable(slicePts, sliceBreaks, probe, profile)
        if (tightSlice.size >= slicePts.size) return points to breaks

        val mergedPts = ArrayList<GraphVec>(points.size - (slicePts.size - tightSlice.size))
        val mergedBreaks = ArrayList<Boolean>(mergedPts.size)
        for (i in 0 until clampedStart) {
            mergedPts.add(points[i])
            mergedBreaks.add(breaks.getOrElse(i) { false })
        }
        for (i in tightSlice.indices) {
            mergedPts.add(tightSlice[i])
            if (i < tightSlice.lastIndex) mergedBreaks.add(tightSliceBreaks[i])
        }
        for (i in (clampedEnd + 1)..points.lastIndex) {
            mergedBreaks.add(breaks.getOrElse(i - 1) { false })
            mergedPts.add(points[i])
        }
        return mergedPts to BooleanArray(mergedBreaks.size) { mergedBreaks[it] }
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

    private fun tightenWalkable(
        points: List<GraphVec>,
        breaks: BooleanArray,
        probe: WalkProbe,
        profile: MovementProfile,
    ): Pair<List<GraphVec>, BooleanArray> {
        if (points.size < 3 || probe === NoOpWalkProbe) return points to breaks

        val outPoints = ArrayList<GraphVec>(points.size)
        val outBreaks = ArrayList<Boolean>(points.size)
        var i = 0
        outPoints.add(points[0])

        while (i < points.lastIndex) {
            val maxJ = min(points.lastIndex, i + MAX_LOOKAHEAD)
            var chosen = i + 1
            var shortcutCrests: List<GraphVec>? = null

            if (!breaks.getOrElse(i) { false }) {
                for (j in maxJ downTo i + 2) {
                    if (hasBreakBetween(breaks, i, j)) continue
                    val a = points[i]
                    val b = points[j]
                    val directSq = a.distanceSq(b)
                    if (directSq > MAX_SHORTCUT_DIST_SQ) continue
                    val direct = sqrt(directSq)
                    var segSum = 0.0
                    for (k in i until j) segSum += points[k].distance(points[k + 1])
                    if (direct >= segSum * 0.995) continue
                    val traced = traceWalkableLine(probe, a, b, profile)
                    if (traced != null) {
                        chosen = j
                        shortcutCrests = traced
                        break
                    }
                }
            }

            if (shortcutCrests != null && shortcutCrests.isNotEmpty()) {
                for (crest in shortcutCrests) {
                    outBreaks.add(false)
                    outPoints.add(crest)
                }
                outBreaks.add(false)
                outPoints.add(points[chosen])
            } else {
                outBreaks.add(chosen == i + 1 && breaks.getOrElse(i) { false })
                outPoints.add(points[chosen])
            }
            i = chosen
        }

        return outPoints to BooleanArray(outBreaks.size) { outBreaks[it] }
    }

    private fun hasBreakBetween(breaks: BooleanArray, from: Int, to: Int): Boolean {
        for (k in from until to) {
            if (breaks.getOrElse(k) { false }) return true
        }
        return false
    }

    internal fun isWalkableLine(
        probe: WalkProbe,
        a: GraphVec,
        b: GraphVec,
        profile: MovementProfile = MovementProfile.DEFAULT,
    ): Boolean = traceWalkableLine(probe, a, b, profile) != null

    private fun traceWalkableLine(
        probe: WalkProbe,
        a: GraphVec,
        b: GraphVec,
        profile: MovementProfile,
    ): List<GraphVec>? {
        if (probe === NoOpWalkProbe) return null
        val ax = a.x + 0.5
        val ay = a.y
        val az = a.z + 0.5
        val bx = b.x + 0.5
        val by = b.y
        val bz = b.z + 0.5
        val horizDist = sqrt((bx - ax) * (bx - ax) + (bz - az) * (bz - az))
        if (horizDist < 0.25) return if (abs(by - ay) <= profile.jumpPeakHeight) emptyList() else null

        val startBx = floor(ax).toInt()
        val startBz = floor(az).toInt()
        var curY = snapStandableY(probe, startBx, floor(ay).toInt(), startBz, profile.maxSafeDrop) ?: return null
        var prevBx = startBx
        var prevBz = startBz

        var crests: MutableList<GraphVec>? = null
        var maxDeviationY = 0.0
        var peakPoint: GraphVec? = null

        val steps = max(2, ceil(horizDist / 0.5).toInt())
        for (step in 1..steps) {
            val t = step.toDouble() / steps
            val sx = ax + (bx - ax) * t
            val sz = az + (bz - az) * t
            val cx = floor(sx).toInt()
            val cz = floor(sz).toInt()
            if (cx == prevBx && cz == prevBz) continue

            if (cx != prevBx && cz != prevBz) {
                if (!cellClear(probe, cx, curY, prevBz) || !cellClear(probe, prevBx, curY, cz)) return null
            }

            val nextY = findStepY(probe, prevBx, curY, prevBz, cx, cz, profile) ?: return null
            val expectedY = ay + (by - ay) * t
            val dev = abs(nextY - expectedY)
            if (dev > maxDeviationY) {
                maxDeviationY = dev
                peakPoint = GraphVec(cx.toDouble(), nextY.toDouble(), cz.toDouble())
            }
            curY = nextY
            prevBx = cx
            prevBz = cz
        }

        if (abs(curY - floor(by).toInt()) > 2) return null
        if (maxDeviationY >= 1.0 && peakPoint != null) {
            val peakEye = GraphVec(peakPoint.x + 0.5, peakPoint.y + 1.2, peakPoint.z + 0.5)
            val aEye = GraphVec(ax, ay + 1.2, az)
            val bEye = GraphVec(bx, by + 1.2, bz)
            if (!probe.canSee(aEye, peakEye) || !probe.canSee(peakEye, bEye)) return null
            crests = mutableListOf(peakPoint)
        } else {
            if (!probe.canSee(GraphVec(ax, ay + 1.2, az), GraphVec(bx, by + 1.2, bz))) return null
        }
        return crests ?: emptyList()
    }

    private fun findStepY(
        probe: WalkProbe,
        fromX: Int,
        fromY: Int,
        fromZ: Int,
        toX: Int,
        toZ: Int,
        profile: MovementProfile,
    ): Int? {
        if (isStandable(probe, toX, fromY, toZ)) return fromY

        val toFeet = probe.cell(toX, fromY, toZ)
        if (toFeet == CellKind.TALL_SOLID && profile.canClearFence) {
            val jumpTop = max(2, profile.maxJumpBlocks)
            if (hasHeadroom(probe, fromX, fromY, fromZ, 2) &&
                probe.cell(toX, fromY + 1, toZ).passable &&
                probe.cell(toX, fromY + 2, toZ).passable
            ) {
                if (isStandable(probe, toX, fromY + 2, toZ) && profile.maxJumpBlocks >= 2) return fromY + 2
                if (jumpTop >= 2) return fromY + 2
            }
        }

        for (jump in 1..profile.maxJumpBlocks) {
            if (!hasHeadroom(probe, fromX, fromY, fromZ, jump)) break
            if (isStandable(probe, toX, fromY + jump, toZ)) return fromY + jump
        }

        if (cellClear(probe, toX, fromY, toZ)) {
            val maxDrop = min(STRING_PULL_MAX_DROP, profile.maxSafeDrop)
            for (drop in 1..maxDrop) {
                val y = fromY - drop
                if (isStandable(probe, toX, y, toZ)) return y
                if (!probe.cell(toX, y, toZ).passable) return null
            }
        }
        return null
    }

    private fun hasHeadroom(probe: WalkProbe, x: Int, y: Int, z: Int, jumpHeight: Int): Boolean {
        for (dy in 2..(jumpHeight + 1)) {
            if (!probe.cell(x, y + dy, z).passable) return false
        }
        return true
    }

    internal fun findLocalWalkBridge(
        probe: WalkProbe,
        from: GraphVec,
        to: GraphVec,
        profile: MovementProfile = MovementProfile.DEFAULT,
        maxExpansions: Int = MAX_BRIDGE_EXPANSIONS,
    ): List<GraphVec>? {
        if (probe === NoOpWalkProbe) return null
        if (from.distance(to) > MAX_BRIDGE_DIST) return null

        val sx0 = floor(from.x).toInt()
        val sy0 = floor(from.y).toInt()
        val sz0 = floor(from.z).toInt()
        val gx0 = floor(to.x).toInt()
        val gy0 = floor(to.y).toInt()
        val gz0 = floor(to.z).toInt()

        val startY = snapStandableY(probe, sx0, sy0, sz0, profile.maxSafeDrop) ?: return null
        val goalY = snapStandableY(probe, gx0, gy0, gz0, profile.maxSafeDrop) ?: gy0
        if (sx0 == gx0 && startY == goalY && sz0 == gz0) return listOf(GraphVec(gx0.toDouble(), goalY.toDouble(), gz0.toDouble()))

        val minX = min(sx0, gx0) - BRIDGE_PAD_XZ
        val maxX = max(sx0, gx0) + BRIDGE_PAD_XZ
        val minY = min(startY, goalY) - BRIDGE_PAD_DOWN
        val maxY = max(startY, goalY) + BRIDGE_PAD_UP
        val minZ = min(sz0, gz0) - BRIDGE_PAD_XZ
        val maxZ = max(sz0, gz0) + BRIDGE_PAD_XZ

        val sizeX = maxX - minX + 1
        val sizeY = maxY - minY + 1
        val sizeZ = maxZ - minZ + 1
        val total = sizeX * sizeY * sizeZ
        if (total <= 0 || total > 131_072) return null

        val cellCache = ByteArray(total)
        val gScore = DoubleArray(total) { Double.POSITIVE_INFINITY }
        val parent = IntArray(total) { -1 }
        val closed = BooleanArray(total)

        fun flatIndex(x: Int, y: Int, z: Int): Int =
            ((y - minY) * sizeZ + (z - minZ)) * sizeX + (x - minX)

        fun inBounds(x: Int, y: Int, z: Int): Boolean =
            x in minX..maxX && y in minY..maxY && z in minZ..maxZ

        fun kindAt(x: Int, y: Int, z: Int): CellKind {
            if (!inBounds(x, y, z)) return probe.cell(x, y, z)
            val idx = flatIndex(x, y, z)
            val cached = cellCache[idx].toInt()
            if (cached != 0) return CELL_KINDS[cached - 1]
            val fetched = probe.cell(x, y, z)
            cellCache[idx] = (fetched.ordinal + 1).toByte()
            return fetched
        }

        fun standable(x: Int, y: Int, z: Int): Boolean {
            val feet = kindAt(x, y, z)
            if (!feet.holdsFeet) return false
            val head = kindAt(x, y + 1, z)
            if (!head.passable) return false
            return when (feet) {
                CellKind.LOW_SOLID -> kindAt(x, y + 2, z).passable
                CellKind.CLIMB, CellKind.WATER -> true
                else -> kindAt(x, y - 1, z).supportsStanding
            }
        }

        fun clear(x: Int, y: Int, z: Int): Boolean {
            val feet = kindAt(x, y, z)
            if (!feet.holdsFeet) return false
            if (!kindAt(x, y + 1, z).passable) return false
            return feet != CellKind.LOW_SOLID || kindAt(x, y + 2, z).passable
        }

        fun headroom(x: Int, y: Int, z: Int, jumpHeight: Int): Boolean {
            for (dy in 2..(jumpHeight + 1)) {
                if (!kindAt(x, y + dy, z).passable) return false
            }
            return true
        }

        val heap = LocalHeap()
        val startIdx = flatIndex(sx0, startY, sz0)
        gScore[startIdx] = 0.0
        heap.push(startIdx, octileHeuristic(sx0, startY, sz0, gx0, goalY, gz0, profile))

        var expanded = 0
        var goalIdx = -1

        fun relax(nx: Int, ny: Int, nz: Int, fromIdx: Int, newG: Double) {
            if (!inBounds(nx, ny, nz)) return
            val nIdx = flatIndex(nx, ny, nz)
            if (closed[nIdx] || newG >= gScore[nIdx]) return
            gScore[nIdx] = newG
            parent[nIdx] = fromIdx
            heap.push(nIdx, newG + octileHeuristic(nx, ny, nz, gx0, goalY, gz0, profile))
        }

        val maxJump = profile.maxJumpBlocks
        val maxDrop = profile.maxSafeDrop

        while (heap.size > 0 && expanded < maxExpansions) {
            val cur = heap.pop()
            if (closed[cur]) continue
            closed[cur] = true
            expanded++

            val rem = cur % (sizeX * sizeZ)
            val cy = cur / (sizeX * sizeZ) + minY
            val cz = rem / sizeX + minZ
            val cx = rem % sizeX + minX

            val dxGoal = cx - gx0
            val dyGoal = cy - goalY
            val dzGoal = cz - gz0
            if (dxGoal * dxGoal + dzGoal * dzGoal <= 2 && abs(dyGoal) <= 1) {
                goalIdx = cur
                break
            }

            val curG = gScore[cur]
            for (d in 0 until 8) {
                val dx = DIR_X[d]
                val dz = DIR_Z[d]
                val nx = cx + dx
                val nz = cz + dz
                if (dx != 0 && dz != 0) {
                    if (clear(nx, cy, cz) && clear(cx, cy, nz) && standable(nx, cy, nz)) {
                        val waterPen = if (kindAt(nx, cy, nz) == CellKind.WATER) 0.7 else 0.0
                        relax(nx, cy, nz, cur, curG + 1.4142135623730951 + waterPen)
                    }
                    continue
                }
                if (standable(nx, cy, nz)) {
                    val waterPen = if (kindAt(nx, cy, nz) == CellKind.WATER) 0.7 else 0.0
                    relax(nx, cy, nz, cur, curG + 1.0 + waterPen)
                } else {
                    var climbed = false
                    for (jump in 1..maxJump) {
                        if (!headroom(cx, cy, cz, jump)) break
                        if (standable(nx, cy + jump, nz)) {
                            relax(nx, cy + jump, nz, cur, curG + 1.0 + 0.55 * jump)
                            climbed = true
                            break
                        }
                    }
                    if (!climbed && profile.canClearFence && kindAt(nx, cy, nz) == CellKind.TALL_SOLID) {
                        val landX = nx + dx
                        val landZ = nz + dz
                        if (headroom(cx, cy, cz, 2) &&
                            kindAt(nx, cy + 1, nz).passable &&
                            kindAt(nx, cy + 2, nz).passable &&
                            kindAt(landX, cy + 1, landZ).passable &&
                            kindAt(landX, cy + 2, landZ).passable
                        ) {
                            if (standable(landX, cy, landZ)) {
                                relax(landX, cy, landZ, cur, curG + 2.6)
                            } else if (standable(landX, cy + 1, landZ)) {
                                relax(landX, cy + 1, landZ, cur, curG + 3.0)
                            }
                        }
                    }
                    if (!climbed && clear(nx, cy, nz)) {
                        for (drop in 1..maxDrop) {
                            val ly = cy - drop
                            if (standable(nx, ly, nz)) {
                                relax(nx, ly, nz, cur, curG + 1.0 + 0.35 * drop)
                                break
                            }
                            if (!kindAt(nx, ly, nz).passable) break
                        }
                    }
                }
            }

            if (kindAt(cx, cy, cz) == CellKind.CLIMB) {
                if (kindAt(cx, cy + 1, cz) == CellKind.CLIMB && kindAt(cx, cy + 2, cz).passable) {
                    relax(cx, cy + 1, cz, cur, curG + 1.15)
                }
                if (kindAt(cx, cy - 1, cz) == CellKind.CLIMB) {
                    relax(cx, cy - 1, cz, cur, curG + 1.15)
                }
            }
        }

        if (goalIdx == -1) return null
        val traced = ArrayList<GraphVec>()
        var trace = goalIdx
        while (trace != -1) {
            val rem = trace % (sizeX * sizeZ)
            val ty = trace / (sizeX * sizeZ) + minY
            val tz = rem / sizeX + minZ
            val tx = rem % sizeX + minX
            val yOffset = if (kindAt(tx, ty, tz) == CellKind.LOW_SOLID) 0.5 else 0.0
            traced.add(GraphVec(tx.toDouble(), ty.toDouble() + yOffset, tz.toDouble()))
            trace = parent[trace]
        }
        traced.reverse()
        val corners = collapseCollinear(traced)
        return tightenWalkable(corners, BooleanArray(max(0, corners.size - 1)), probe, profile).first
    }

    private fun collapseCollinear(points: List<GraphVec>): List<GraphVec> {
        if (points.size < 3) return points
        val out = ArrayList<GraphVec>(points.size)
        out.add(points.first())
        for (i in 1 until points.lastIndex) {
            val prev = points[i - 1]
            val cur = points[i]
            val next = points[i + 1]
            val sameDir = (cur.x - prev.x == next.x - cur.x) &&
                (cur.y - prev.y == next.y - cur.y) &&
                (cur.z - prev.z == next.z - cur.z)
            if (!sameDir) out.add(cur)
        }
        out.add(points.last())
        return out
    }

    private fun snapStandableY(probe: WalkProbe, x: Int, y: Int, z: Int, maxDrop: Int): Int? {
        if (isStandable(probe, x, y, z)) return y
        if (isStandable(probe, x, y + 1, z)) return y + 1
        for (drop in 1..maxDrop) {
            if (isStandable(probe, x, y - drop, z)) return y - drop
        }
        return null
    }

    private fun isStandable(probe: WalkProbe, x: Int, y: Int, z: Int): Boolean {
        val feet = probe.cell(x, y, z)
        if (!feet.holdsFeet) return false
        if (!probe.cell(x, y + 1, z).passable) return false
        return when (feet) {
            CellKind.LOW_SOLID -> probe.cell(x, y + 2, z).passable
            CellKind.CLIMB, CellKind.WATER -> true
            else -> probe.cell(x, y - 1, z).supportsStanding
        }
    }

    private fun cellClear(probe: WalkProbe, x: Int, y: Int, z: Int): Boolean {
        val feet = probe.cell(x, y, z)
        if (!feet.holdsFeet) return false
        if (!probe.cell(x, y + 1, z).passable) return false
        return feet != CellKind.LOW_SOLID || probe.cell(x, y + 2, z).passable
    }

    private fun octileHeuristic(x: Int, y: Int, z: Int, gx: Int, gy: Int, gz: Int, profile: MovementProfile): Double {
        val dx = abs(x - gx)
        val dz = abs(z - gz)
        val dy = gy - y
        val minXZ = min(dx, dz)
        val maxXZ = max(dx, dz)
        val vertCost = if (dy > 0) dy * (0.55 / max(1, profile.maxJumpBlocks)) else (-dy) * 0.35
        return (maxXZ - minXZ) + minXZ * 1.4142135623730951 + vertCost
    }

    private fun polylineLength(start: GraphVec, points: List<GraphVec>, target: GraphVec): Double {
        if (points.isEmpty()) return start.distance(target)
        var total = start.distance(points.first())
        for (i in 0 until points.lastIndex) total += points[i].distance(points[i + 1])
        return total + points.last().distance(target)
    }

    private class LocalHeap {
        private var nodes = IntArray(256)
        private var keys = DoubleArray(256)
        var size = 0
            private set

        fun push(node: Int, key: Double) {
            if (size == nodes.size) {
                nodes = nodes.copyOf(nodes.size shl 1)
                keys = keys.copyOf(keys.size shl 1)
            }
            var i = size++
            while (i > 0) {
                val p = (i - 1) ushr 1
                if (key >= keys[p]) break
                nodes[i] = nodes[p]
                keys[i] = keys[p]
                i = p
            }
            nodes[i] = node
            keys[i] = key
        }

        fun pop(): Int {
            val result = nodes[0]
            val last = --size
            if (last > 0) {
                val movedNode = nodes[last]
                val movedKey = keys[last]
                var i = 0
                val half = last ushr 1
                while (i < half) {
                    var child = (i shl 1) + 1
                    val right = child + 1
                    if (right < last && keys[right] < keys[child]) child = right
                    if (movedKey <= keys[child]) break
                    nodes[i] = nodes[child]
                    keys[i] = keys[child]
                    i = child
                }
                nodes[i] = movedNode
                keys[i] = movedKey
            }
            return result
        }
    }

    private val CELL_KINDS = CellKind.entries.toTypedArray()
    private val DIR_X = intArrayOf(1, -1, 0, 0, 1, 1, -1, -1)
    private val DIR_Z = intArrayOf(0, 0, 1, -1, 1, -1, 1, -1)
}
