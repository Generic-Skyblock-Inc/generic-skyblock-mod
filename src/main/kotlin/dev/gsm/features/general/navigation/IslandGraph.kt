package dev.gsm.features.general.navigation

import dev.gsm.util.stripFormatting
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import net.minecraft.world.phys.Vec3
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal data class GraphVec(val x: Double, val y: Double, val z: Double) {
    operator fun plus(other: GraphVec) = GraphVec(x + other.x, y + other.y, z + other.z)

    operator fun minus(other: GraphVec) = GraphVec(x - other.x, y - other.y, z - other.z)

    operator fun times(scale: Double) = GraphVec(x * scale, y * scale, z * scale)

    fun dot(other: GraphVec): Double = x * other.x + y * other.y + z * other.z

    fun lengthSq(): Double = x * x + y * y + z * z

    fun length(): Double = sqrt(lengthSq())

    fun distanceSq(other: GraphVec): Double {
        val dx = x - other.x
        val dy = y - other.y
        val dz = z - other.z
        return dx * dx + dy * dy + dz * dz
    }

    fun distance(other: GraphVec): Double = sqrt(distanceSq(other))

    fun normalize(): GraphVec {
        val lenSq = lengthSq()
        if (lenSq <= EPSILON_SQ) return ZERO
        val inv = 1.0 / sqrt(lenSq)
        return GraphVec(x * inv, y * inv, z * inv)
    }

    fun addHalf(): GraphVec = GraphVec(x + 0.5, y + 0.5, z + 0.5)

    fun nearestPointOnLine(start: GraphVec, end: GraphVec): GraphVec {
        val seg = end - start
        val dp = seg.lengthSq()
        val t = if (dp > 0.0) ((this - start).dot(seg) / dp).coerceIn(0.0, 1.0) else 0.0
        return start + seg * t
    }

    fun toVec3(): Vec3 = Vec3(x, y, z)

    companion object {
        val ZERO = GraphVec(0.0, 0.0, 0.0)
        private const val EPSILON_SQ = 1e-12

        fun of(vec: Vec3): GraphVec = GraphVec(vec.x, vec.y, vec.z)
    }
}

internal data class IslandGraphNode(
    val id: Int,
    val position: GraphVec,
    val name: String?,
    val tags: Set<String>,
    val neighbours: Map<Int, Double>,
) {
    val cleanName: String? = name?.let(::stripFormatting)?.trim()?.takeIf(String::isNotEmpty)

    fun hasTag(tag: String): Boolean = tag in tags
}

internal data class EdgeProjection(
    val fromIndex: Int,
    val toIndex: Int,
    val projected: GraphVec,
    val distanceSq: Double,
    val weightToEnd: Double,
)

internal class SpatialHashGrid(
    private val xs: DoubleArray,
    private val ys: DoubleArray,
    private val zs: DoubleArray,
) {
    private val tableMask: Int
    private val keys: LongArray
    private val cellOffsets: IntArray
    private val cellCounts: IntArray
    private val packedIndices: IntArray
    private val occupied: BooleanArray

    init {
        val count = xs.size
        if (count == 0) {
            tableMask = 0
            keys = LongArray(1)
            cellOffsets = IntArray(1)
            cellCounts = IntArray(1)
            packedIndices = IntArray(0)
            occupied = BooleanArray(1)
        } else {
            val nodeKeys = LongArray(count) { i ->
                packCell(cellCoord(xs[i]), cellCoord(ys[i]), cellCoord(zs[i]))
            }
            var capacity = 16
            while (capacity < count * 2) capacity = capacity shl 1
            val mask = capacity - 1
            val tmpKeys = LongArray(capacity)
            val tmpOccupied = BooleanArray(capacity)
            val tmpCounts = IntArray(capacity)

            for (i in 0 until count) {
                val key = nodeKeys[i]
                var slot = mix(key) and mask
                while (tmpOccupied[slot] && tmpKeys[slot] != key) {
                    slot = (slot + 1) and mask
                }
                if (!tmpOccupied[slot]) {
                    tmpOccupied[slot] = true
                    tmpKeys[slot] = key
                }
                tmpCounts[slot]++
            }

            val offsets = IntArray(capacity)
            var cursor = 0
            for (slot in 0 until capacity) {
                if (tmpOccupied[slot]) {
                    offsets[slot] = cursor
                    cursor += tmpCounts[slot]
                }
            }

            val packed = IntArray(count)
            val writePos = offsets.copyOf()
            for (i in 0 until count) {
                val key = nodeKeys[i]
                var slot = mix(key) and mask
                while (tmpKeys[slot] != key) {
                    slot = (slot + 1) and mask
                }
                packed[writePos[slot]++] = i
            }

            tableMask = mask
            keys = tmpKeys
            occupied = tmpOccupied
            cellOffsets = offsets
            cellCounts = tmpCounts
            packedIndices = packed
        }
    }

    fun nearestIndex(x: Double, y: Double, z: Double): Int {
        val count = xs.size
        if (count == 0) return -1
        val cx = cellCoord(x)
        val cy = cellCoord(y)
        val cz = cellCoord(z)
        var bestIdx = -1
        var bestDistSq = Double.MAX_VALUE

        for (radius in 0..MAX_SHELL_RADIUS) {
            if (bestIdx != -1) {
                val shellMin = shellMinDistSq(x, y, z, cx, cy, cz, radius)
                if (shellMin >= bestDistSq) return bestIdx
            }
            forEachShellCell(cx, cy, cz, radius) { gx, gy, gz ->
                if (bestIdx != -1 && cellMinDistSq(x, y, z, gx, gy, gz) >= bestDistSq) return@forEachShellCell
                val slot = findSlot(packCell(gx, gy, gz))
                if (slot < 0) return@forEachShellCell
                val start = cellOffsets[slot]
                val end = start + cellCounts[slot]
                for (p in start until end) {
                    val idx = packedIndices[p]
                    val dx = xs[idx] - x
                    val dy = ys[idx] - y
                    val dz = zs[idx] - z
                    val dSq = dx * dx + dy * dy + dz * dz
                    if (dSq < bestDistSq) {
                        bestDistSq = dSq
                        bestIdx = idx
                    }
                }
            }
        }
        if (bestIdx != -1) return bestIdx

        for (i in 0 until count) {
            val dx = xs[i] - x
            val dy = ys[i] - y
            val dz = zs[i] - z
            val dSq = dx * dx + dy * dy + dz * dz
            if (dSq < bestDistSq) {
                bestDistSq = dSq
                bestIdx = i
            }
        }
        return bestIdx
    }

    fun nearestIndices(x: Double, y: Double, z: Double, limit: Int, maxDistSq: Double = Double.POSITIVE_INFINITY): IntArray {
        val count = xs.size
        if (count == 0 || limit <= 0) return IntArray(0)
        val cap = min(limit, count)
        val topIdx = IntArray(cap)
        val topDist = DoubleArray(cap)
        var size = 0

        fun consider(idx: Int, dSq: Double) {
            if (dSq > maxDistSq) return
            if (size == cap && dSq >= topDist[size - 1]) return
            var pos = if (size < cap) size++ else size - 1
            while (pos > 0 && dSq < topDist[pos - 1]) {
                topDist[pos] = topDist[pos - 1]
                topIdx[pos] = topIdx[pos - 1]
                pos--
            }
            topDist[pos] = dSq
            topIdx[pos] = idx
        }

        val cx = cellCoord(x)
        val cy = cellCoord(y)
        val cz = cellCoord(z)
        val maxRadius = if (maxDistSq.isFinite() && maxDistSq < MAX_SHELL_DIST_SQ) {
            min(MAX_SHELL_RADIUS, (sqrt(maxDistSq) / CELL_SIZE).toInt() + 1)
        } else {
            MAX_SHELL_RADIUS
        }

        for (radius in 0..maxRadius) {
            val cutoff = if (size == cap) min(maxDistSq, topDist[size - 1]) else maxDistSq
            if (shellMinDistSq(x, y, z, cx, cy, cz, radius) > cutoff) break
            forEachShellCell(cx, cy, cz, radius) { gx, gy, gz ->
                val cellCutoff = if (size == cap) min(maxDistSq, topDist[size - 1]) else maxDistSq
                if (cellMinDistSq(x, y, z, gx, gy, gz) > cellCutoff) return@forEachShellCell
                val slot = findSlot(packCell(gx, gy, gz))
                if (slot < 0) return@forEachShellCell
                val start = cellOffsets[slot]
                val end = start + cellCounts[slot]
                for (p in start until end) {
                    val idx = packedIndices[p]
                    val dx = xs[idx] - x
                    val dy = ys[idx] - y
                    val dz = zs[idx] - z
                    consider(idx, dx * dx + dy * dy + dz * dz)
                }
            }
        }

        if (size < cap && (!maxDistSq.isFinite() || maxDistSq >= MAX_SHELL_DIST_SQ)) {
            size = 0
            for (i in 0 until count) {
                val dx = xs[i] - x
                val dy = ys[i] - y
                val dz = zs[i] - z
                consider(i, dx * dx + dy * dy + dz * dz)
            }
        }
        return if (size == cap) topIdx else topIdx.copyOf(size)
    }

    private fun findSlot(key: Long): Int {
        var slot = mix(key) and tableMask
        while (occupied[slot]) {
            if (keys[slot] == key) return slot
            slot = (slot + 1) and tableMask
        }
        return -1
    }

    private inline fun forEachShellCell(cx: Int, cy: Int, cz: Int, r: Int, visit: (Int, Int, Int) -> Unit) {
        if (r == 0) {
            visit(cx, cy, cz)
            return
        }
        for (dx in -r..r) {
            for (dy in -r..r) {
                for (dz in -r..r) {
                    if (dx == -r || dx == r || dy == -r || dy == r || dz == -r || dz == r) {
                        visit(cx + dx, cy + dy, cz + dz)
                    }
                }
            }
        }
    }

    private fun shellMinDistSq(x: Double, y: Double, z: Double, cx: Int, cy: Int, cz: Int, r: Int): Double {
        if (r <= 0) return 0.0
        val innerMinX = ((cx - r + 1) shl CELL_SHIFT).toDouble()
        val innerMaxX = ((cx + r) shl CELL_SHIFT).toDouble()
        val innerMinY = ((cy - r + 1) shl CELL_SHIFT).toDouble()
        val innerMaxY = ((cy + r) shl CELL_SHIFT).toDouble()
        val innerMinZ = ((cz - r + 1) shl CELL_SHIFT).toDouble()
        val innerMaxZ = ((cz + r) shl CELL_SHIFT).toDouble()
        val dx = min(x - innerMinX, innerMaxX - x)
        val dy = min(y - innerMinY, innerMaxY - y)
        val dz = min(z - innerMinZ, innerMaxZ - z)
        val m = min(dx, min(dy, dz)).coerceAtLeast(0.0)
        return m * m
    }

    private fun cellMinDistSq(x: Double, y: Double, z: Double, gx: Int, gy: Int, gz: Int): Double {
        val minX = (gx shl CELL_SHIFT).toDouble()
        val maxX = ((gx + 1) shl CELL_SHIFT).toDouble()
        val minY = (gy shl CELL_SHIFT).toDouble()
        val maxY = ((gy + 1) shl CELL_SHIFT).toDouble()
        val minZ = (gz shl CELL_SHIFT).toDouble()
        val maxZ = ((gz + 1) shl CELL_SHIFT).toDouble()
        val dx = when {
            x < minX -> minX - x
            x > maxX -> x - maxX
            else -> 0.0
        }
        val dy = when {
            y < minY -> minY - y
            y > maxY -> y - maxY
            else -> 0.0
        }
        val dz = when {
            z < minZ -> minZ - z
            z > maxZ -> z - maxZ
            else -> 0.0
        }
        return dx * dx + dy * dy + dz * dz
    }

    private companion object {
        const val CELL_SHIFT = 4
        const val CELL_SIZE = 1 shl CELL_SHIFT
        const val MAX_SHELL_RADIUS = 10
        const val MAX_SHELL_DIST_SQ = (MAX_SHELL_RADIUS * CELL_SIZE).toDouble() * (MAX_SHELL_RADIUS * CELL_SIZE).toDouble()

        fun cellCoord(v: Double): Int = floor(v).toInt() shr CELL_SHIFT

        fun packCell(cx: Int, cy: Int, cz: Int): Long =
            ((cx.toLong() and 0x1FFFFFL) shl 42) or ((cy.toLong() and 0x1FFFFFL) shl 21) or (cz.toLong() and 0x1FFFFFL)

        fun mix(k: Long): Int {
            var h = k xor (k ushr 33)
            h *= -0xae502812aa7333L
            h = h xor (h ushr 33)
            return h.toInt()
        }
    }
}

internal class IslandGraph(nodes: List<IslandGraphNode>) {
    val nodes: List<IslandGraphNode> = nodes.sortedBy { it.id }
    val count: Int = this.nodes.size

    private val idToIndex = HashMap<Int, Int>(count * 2)
    val xs = DoubleArray(count)
    val ys = DoubleArray(count)
    val zs = DoubleArray(count)
    val edgeStart = IntArray(count + 1)
    val edgeTo: IntArray
    val edgeWeight: DoubleArray
    val isTeleportEdge: BooleanArray
    val heuristicScale: Double

    private val spatialGrid: SpatialHashGrid

    val npcNodes: List<IslandGraphNode> = this.nodes.filter {
        it.hasTag(TAG_NPC) && it.cleanName != null && it.cleanName != NO_AREA
    }

    val navigableNodes: List<IslandGraphNode> = this.nodes.filter { node ->
        node.cleanName != null && node.cleanName != NO_AREA && node.tags.any { it in NAVIGABLE_TAGS }
    }

    val warpNodes: List<IslandGraphNode> = this.nodes.filter { node ->
        node.hasTag(TAG_WARP) && node.cleanName?.let { it.startsWith("/warp ", true) || it.equals("/hub", true) } == true
    }

    init {
        var totalEdges = 0
        for (i in 0 until count) {
            val node = this.nodes[i]
            idToIndex[node.id] = i
            xs[i] = node.position.x
            ys[i] = node.position.y
            zs[i] = node.position.z
            totalEdges += node.neighbours.size
        }

        val targets = IntArray(totalEdges)
        val weights = DoubleArray(totalEdges)
        val teleports = BooleanArray(totalEdges)
        var cursor = 0
        var minScale = 1.0

        for (i in 0 until count) {
            edgeStart[i] = cursor
            val node = this.nodes[i]
            val srcTeleport = node.hasTag(TAG_TELEPORT_PAD) || node.hasTag(TAG_WARP)
            val sx = xs[i]
            val sy = ys[i]
            val sz = zs[i]
            for ((targetId, weight) in node.neighbours) {
                val targetIdx = idToIndex[targetId] ?: continue
                targets[cursor] = targetIdx
                weights[cursor] = weight
                val dx = xs[targetIdx] - sx
                val dy = ys[targetIdx] - sy
                val dz = zs[targetIdx] - sz
                val dist = sqrt(dx * dx + dy * dy + dz * dz)
                val dstNode = this.nodes[targetIdx]
                teleports[cursor] = srcTeleport || dstNode.hasTag(TAG_TELEPORT_PAD) || dstNode.hasTag(TAG_WARP) || dist > TELEPORT_EDGE_DIST
                if (dist > 0.1) {
                    val ratio = weight / dist
                    if (ratio < minScale) minScale = ratio
                }
                cursor++
            }
        }
        edgeStart[count] = cursor
        edgeTo = if (cursor == totalEdges) targets else targets.copyOf(cursor)
        edgeWeight = if (cursor == totalEdges) weights else weights.copyOf(cursor)
        isTeleportEdge = if (cursor == totalEdges) teleports else teleports.copyOf(cursor)
        heuristicScale = minScale.coerceIn(0.0, 1.0)
        spatialGrid = SpatialHashGrid(xs, ys, zs)
    }

    operator fun get(id: Int): IslandGraphNode? = idToIndex[id]?.let(nodes::get)

    fun indexOf(id: Int): Int = idToIndex[id] ?: -1

    fun nodeAt(index: Int): IslandGraphNode = nodes[index]

    fun edgeWeightBetween(fromIndex: Int, toIndex: Int): Double {
        val start = edgeStart[fromIndex]
        val end = edgeStart[fromIndex + 1]
        for (e in start until end) {
            if (edgeTo[e] == toIndex) return edgeWeight[e]
        }
        return -1.0
    }

    fun isTeleportBetween(fromIndex: Int, toIndex: Int): Boolean {
        val start = edgeStart[fromIndex]
        val end = edgeStart[fromIndex + 1]
        for (e in start until end) {
            if (edgeTo[e] == toIndex) return isTeleportEdge[e]
        }
        return false
    }

    fun nearestIndex(pos: GraphVec): Int = spatialGrid.nearestIndex(pos.x, pos.y, pos.z)

    fun nearest(pos: GraphVec): IslandGraphNode? {
        val idx = nearestIndex(pos)
        return if (idx >= 0) nodes[idx] else null
    }

    fun nearest(pos: GraphVec, predicate: (IslandGraphNode) -> Boolean): IslandGraphNode? =
        nodes.asSequence().filter(predicate).minByOrNull { it.position.distanceSq(pos) }

    fun nearestIndices(pos: GraphVec, limit: Int, maxDistSq: Double = Double.POSITIVE_INFINITY): IntArray =
        spatialGrid.nearestIndices(pos.x, pos.y, pos.z, limit, maxDistSq)

    fun nearestCandidates(pos: GraphVec, limit: Int, maxDistSq: Double = Double.POSITIVE_INFINITY): List<IslandGraphNode> {
        val indices = nearestIndices(pos, limit, maxDistSq)
        return List(indices.size) { nodes[indices[it]] }
    }

    fun nearestEdgeProjections(pos: GraphVec, maxDistSq: Double, candidateNodes: Int = 8): List<EdgeProjection> {
        val nearby = nearestIndices(pos, candidateNodes, maxDistSq * 4.0)
        if (nearby.isEmpty()) return emptyList()
        val result = ArrayList<EdgeProjection>()
        for (u in nearby) {
            val ux = xs[u]
            val uy = ys[u]
            val uz = zs[u]
            val start = edgeStart[u]
            val end = edgeStart[u + 1]
            for (e in start until end) {
                if (isTeleportEdge[e]) continue
                val v = edgeTo[e]
                val vx = xs[v]
                val vy = ys[v]
                val vz = zs[v]
                val segX = vx - ux
                val segY = vy - uy
                val segZ = vz - uz
                val lenSq = segX * segX + segY * segY + segZ * segZ
                if (lenSq < 4.0) continue
                val t = ((pos.x - ux) * segX + (pos.y - uy) * segY + (pos.z - uz) * segZ) / lenSq
                if (t <= 0.08 || t >= 0.92) continue
                val px = ux + segX * t
                val py = uy + segY * t
                val pz = uz + segZ * t
                val dx = pos.x - px
                val dy = pos.y - py
                val dz = pos.z - pz
                val dSq = dx * dx + dy * dy + dz * dz
                if (dSq <= maxDistSq) {
                    val remainingWeight = edgeWeight[e] * (1.0 - t)
                    result.add(EdgeProjection(u, v, GraphVec(px, py, pz), dSq, remainingWeight))
                }
            }
        }
        return result
    }

    fun sameNpcNodes(cleanName: String): List<IslandGraphNode> =
        npcNodes.filter { it.cleanName.equals(cleanName, ignoreCase = true) }

    companion object {
        const val TAG_NPC = "npc"
        const val TAG_WARP = "warp"
        const val TAG_TELEPORT_PAD = "teleport_pad"
        const val NO_AREA = "no_area"
        const val TELEPORT_EDGE_DIST = 35.0
        val NAVIGABLE_TAGS = setOf(
            "npc",
            "area",
            "small_area",
            "poi",
            "slayer",
            "grind_mobs",
            "grind_ores",
            "grind_crops",
            "crimson_miniboss",
        )
    }
}

internal object IslandGraphParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): IslandGraph {
        val root = json.parseToJsonElement(text) as? JsonObject ?: error("Island graph root must be a JSON object")
        val rawNodes = ArrayList<IslandGraphNode>(root.size)
        for ((key, value) in root) {
            val id = key.toIntOrNull() ?: continue
            val obj = value as? JsonObject ?: continue
            val pos = parsePosition(obj.string("Position") ?: continue) ?: continue
            val name = obj.string("Name")
            val tags = (obj["Tags"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()?.takeIf(String::isNotEmpty) }
                .toSet()
            val neighbours = (obj["Neighbours"] as? JsonObject).orEmpty().entries.mapNotNull { (nid, weight) ->
                val targetId = nid.toIntOrNull() ?: return@mapNotNull null
                val dist = (weight as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
                targetId to dist
            }.toMap()
            rawNodes.add(IslandGraphNode(id, pos, name, tags, neighbours))
        }
        val validIds = rawNodes.mapTo(HashSet(rawNodes.size)) { it.id }
        val linked = rawNodes.map { node ->
            if (node.neighbours.keys.all { it in validIds }) node
            else node.copy(neighbours = node.neighbours.filterKeys { it in validIds })
        }
        return IslandGraph(linked)
    }

    private fun parsePosition(raw: String): GraphVec? {
        val first = raw.indexOf(':')
        if (first <= 0) return null
        val second = raw.indexOf(':', first + 1)
        if (second <= first + 1 || raw.indexOf(':', second + 1) != -1) return null
        val x = raw.substring(0, first).toDoubleOrNull()?.takeIf(Double::isFinite) ?: return null
        val y = raw.substring(first + 1, second).toDoubleOrNull()?.takeIf(Double::isFinite) ?: return null
        val z = raw.substring(second + 1).toDoubleOrNull()?.takeIf(Double::isFinite) ?: return null
        return GraphVec(x, y, z)
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}

internal data class GraphPath(val nodes: List<IslandGraphNode>, val distance: Double) {
    val goal: IslandGraphNode get() = nodes.last()
}

internal data class StartSeed(val nodeIndex: Int, val initialCost: Double, val attachmentPoint: GraphVec? = null)

internal data class GoalSeed(val nodeIndex: Int, val endCost: Double = 0.0)

internal class GraphSearchWorkspace {
    var gScore = DoubleArray(0)
        private set
    var parent = IntArray(0)
        private set
    var seenStamp = IntArray(0)
        private set
    var closedStamp = IntArray(0)
        private set
    var goalStamp = IntArray(0)
        private set
    var goalEndCost = DoubleArray(0)
        private set
    var stamp = 0
        private set

    private var heapNode = IntArray(256)
    private var heapKey = DoubleArray(256)
    var heapSize = 0
        private set

    fun prepare(nodeCount: Int): Int {
        if (gScore.size < nodeCount) {
            val next = max(nodeCount, gScore.size * 2)
            gScore = DoubleArray(next)
            parent = IntArray(next)
            seenStamp = IntArray(next)
            closedStamp = IntArray(next)
            goalStamp = IntArray(next)
            goalEndCost = DoubleArray(next)
            stamp = 0
        }
        stamp++
        if (stamp == Int.MAX_VALUE) {
            seenStamp.fill(0)
            closedStamp.fill(0)
            goalStamp.fill(0)
            stamp = 1
        }
        heapSize = 0
        return stamp
    }

    fun push(node: Int, priority: Double) {
        if (heapSize == heapNode.size) {
            val next = heapNode.size shl 1
            heapNode = heapNode.copyOf(next)
            heapKey = heapKey.copyOf(next)
        }
        var i = heapSize++
        while (i > 0) {
            val p = (i - 1) ushr 1
            if (priority >= heapKey[p]) break
            heapNode[i] = heapNode[p]
            heapKey[i] = heapKey[p]
            i = p
        }
        heapNode[i] = node
        heapKey[i] = priority
    }

    fun peekKey(): Double = heapKey[0]

    fun popNode(): Int {
        val result = heapNode[0]
        val lastIdx = --heapSize
        if (lastIdx > 0) {
            val movedNode = heapNode[lastIdx]
            val movedKey = heapKey[lastIdx]
            var i = 0
            val half = lastIdx ushr 1
            while (i < half) {
                var child = (i shl 1) + 1
                val right = child + 1
                if (right < lastIdx && heapKey[right] < heapKey[child]) child = right
                if (movedKey <= heapKey[child]) break
                heapNode[i] = heapNode[child]
                heapKey[i] = heapKey[child]
                i = child
            }
            heapNode[i] = movedNode
            heapKey[i] = movedKey
        }
        return result
    }
}

internal object IslandGraphPathfinder {
    private val workspaceLocal = ThreadLocal.withInitial(::GraphSearchWorkspace)

    fun shortestPath(graph: IslandGraph, start: IslandGraphNode, goal: IslandGraphNode): GraphPath? {
        val startIdx = graph.indexOf(start.id)
        val goalIdx = graph.indexOf(goal.id)
        if (startIdx < 0 || goalIdx < 0) return null
        return shortestPathSingleGoal(graph, listOf(StartSeed(startIdx, 0.0)), goalIdx)
    }

    fun shortestPathToAny(graph: IslandGraph, start: IslandGraphNode, goals: Collection<IslandGraphNode>): GraphPath? {
        if (goals.isEmpty()) return null
        val startIdx = graph.indexOf(start.id)
        if (startIdx < 0) return null
        if (goals.size == 1) {
            val goalIdx = graph.indexOf(goals.first().id)
            return if (goalIdx >= 0) shortestPathSingleGoal(graph, listOf(StartSeed(startIdx, 0.0)), goalIdx) else null
        }
        val goalSeeds = goals.mapNotNull { g -> graph.indexOf(g.id).takeIf { it >= 0 }?.let { GoalSeed(it, 0.0) } }
        return shortestPathSeeded(graph, listOf(StartSeed(startIdx, 0.0)), goalSeeds)
    }

    fun shortestPathSeeded(
        graph: IslandGraph,
        starts: List<StartSeed>,
        goals: List<GoalSeed>,
    ): GraphPath? {
        if (starts.isEmpty() || goals.isEmpty()) return null
        if (goals.size == 1 && goals[0].endCost == 0.0) {
            return shortestPathSingleGoal(graph, starts, goals[0].nodeIndex)
        }
        val ws = workspaceLocal.get()
        val mark = ws.prepare(graph.count)
        val gScore = ws.gScore
        val parent = ws.parent
        val seen = ws.seenStamp
        val closed = ws.closedStamp
        val goalStamp = ws.goalStamp
        val goalEndCost = ws.goalEndCost

        val xs = graph.xs
        val ys = graph.ys
        val zs = graph.zs
        val edgeStart = graph.edgeStart
        val edgeTo = graph.edgeTo
        val edgeWeight = graph.edgeWeight
        val hScale = graph.heuristicScale

        val goalCount = goals.size
        val gx = DoubleArray(goalCount)
        val gy = DoubleArray(goalCount)
        val gz = DoubleArray(goalCount)
        val gEnd = DoubleArray(goalCount)
        var anyNonZeroEnd = false
        for (i in 0 until goalCount) {
            val g = goals[i]
            val idx = g.nodeIndex
            if (idx !in 0 until graph.count) continue
            gx[i] = xs[idx]
            gy[i] = ys[idx]
            gz[i] = zs[idx]
            gEnd[i] = g.endCost
            if (g.endCost > 0.0) anyNonZeroEnd = true
            if (goalStamp[idx] != mark || g.endCost < goalEndCost[idx]) {
                goalStamp[idx] = mark
                goalEndCost[idx] = g.endCost
            }
        }

        fun heuristic(idx: Int): Double {
            if (hScale <= 0.0) return 0.0
            val x = xs[idx]
            val y = ys[idx]
            val z = zs[idx]
            var best = Double.POSITIVE_INFINITY
            for (i in 0 until goalCount) {
                val dx = x - gx[i]
                val dy = y - gy[i]
                val dz = z - gz[i]
                val h = sqrt(dx * dx + dy * dy + dz * dz) * hScale + gEnd[i]
                if (h < best) best = h
            }
            return best
        }

        for (seed in starts) {
            val idx = seed.nodeIndex
            if (idx !in 0 until graph.count) continue
            val cost = seed.initialCost
            if (seen[idx] != mark || cost < gScore[idx]) {
                seen[idx] = mark
                gScore[idx] = cost
                parent[idx] = -1
                ws.push(idx, cost + heuristic(idx))
            }
        }

        var bestGoalIdx = -1
        var bestTotal = Double.POSITIVE_INFINITY

        while (ws.heapSize > 0) {
            if (bestGoalIdx != -1 && ws.peekKey() >= bestTotal) break
            val current = ws.popNode()
            if (closed[current] == mark) continue
            closed[current] = mark
            val currentG = gScore[current]

            if (goalStamp[current] == mark) {
                val total = currentG + goalEndCost[current]
                if (total < bestTotal) {
                    bestTotal = total
                    bestGoalIdx = current
                }
                if (!anyNonZeroEnd) break
            }

            val startEdge = edgeStart[current]
            val endEdge = edgeStart[current + 1]
            for (e in startEdge until endEdge) {
                val next = edgeTo[e]
                if (closed[next] == mark) continue
                val candidate = currentG + edgeWeight[e]
                if (seen[next] != mark || candidate < gScore[next]) {
                    seen[next] = mark
                    gScore[next] = candidate
                    parent[next] = current
                    ws.push(next, candidate + heuristic(next))
                }
            }
        }

        if (bestGoalIdx == -1) return null
        return reconstructPath(graph, parent, bestGoalIdx, bestTotal)
    }

    private fun shortestPathSingleGoal(
        graph: IslandGraph,
        starts: List<StartSeed>,
        goalIdx: Int,
    ): GraphPath? {
        if (goalIdx !in 0 until graph.count) return null
        val ws = workspaceLocal.get()
        val mark = ws.prepare(graph.count)
        val gScore = ws.gScore
        val parent = ws.parent
        val seen = ws.seenStamp
        val closed = ws.closedStamp

        val xs = graph.xs
        val ys = graph.ys
        val zs = graph.zs
        val edgeStart = graph.edgeStart
        val edgeTo = graph.edgeTo
        val edgeWeight = graph.edgeWeight
        val hScale = graph.heuristicScale
        val gx = xs[goalIdx]
        val gy = ys[goalIdx]
        val gz = zs[goalIdx]

        for (seed in starts) {
            val idx = seed.nodeIndex
            if (idx !in 0 until graph.count) continue
            val cost = seed.initialCost
            if (seen[idx] != mark || cost < gScore[idx]) {
                seen[idx] = mark
                gScore[idx] = cost
                parent[idx] = -1
                val h = if (hScale > 0.0) {
                    val dx = xs[idx] - gx
                    val dy = ys[idx] - gy
                    val dz = zs[idx] - gz
                    sqrt(dx * dx + dy * dy + dz * dz) * hScale
                } else 0.0
                ws.push(idx, cost + h)
            }
        }

        while (ws.heapSize > 0) {
            val current = ws.popNode()
            if (closed[current] == mark) continue
            closed[current] = mark
            val currentG = gScore[current]
            if (current == goalIdx) {
                return reconstructPath(graph, parent, goalIdx, currentG)
            }

            val startEdge = edgeStart[current]
            val endEdge = edgeStart[current + 1]
            for (e in startEdge until endEdge) {
                val next = edgeTo[e]
                if (closed[next] == mark) continue
                val candidate = currentG + edgeWeight[e]
                if (seen[next] != mark || candidate < gScore[next]) {
                    seen[next] = mark
                    gScore[next] = candidate
                    parent[next] = current
                    val h = if (hScale > 0.0) {
                        val dx = xs[next] - gx
                        val dy = ys[next] - gy
                        val dz = zs[next] - gz
                        sqrt(dx * dx + dy * dy + dz * dz) * hScale
                    } else 0.0
                    ws.push(next, candidate + h)
                }
            }
        }
        return null
    }

    fun shortestDistancesArray(graph: IslandGraph, startIndex: Int): DoubleArray {
        val result = DoubleArray(graph.count) { Double.POSITIVE_INFINITY }
        if (startIndex !in 0 until graph.count) return result
        val ws = workspaceLocal.get()
        val mark = ws.prepare(graph.count)
        val closed = ws.closedStamp
        val edgeStart = graph.edgeStart
        val edgeTo = graph.edgeTo
        val edgeWeight = graph.edgeWeight

        result[startIndex] = 0.0
        ws.push(startIndex, 0.0)

        while (ws.heapSize > 0) {
            val current = ws.popNode()
            if (closed[current] == mark) continue
            closed[current] = mark
            val currentG = result[current]
            val startEdge = edgeStart[current]
            val endEdge = edgeStart[current + 1]
            for (e in startEdge until endEdge) {
                val next = edgeTo[e]
                if (closed[next] == mark) continue
                val candidate = currentG + edgeWeight[e]
                if (candidate < result[next]) {
                    result[next] = candidate
                    ws.push(next, candidate)
                }
            }
        }
        return result
    }

    fun shortestDistances(graph: IslandGraph, start: IslandGraphNode): Map<Int, Double> {
        val startIdx = graph.indexOf(start.id)
        if (startIdx < 0) return emptyMap()
        val dists = shortestDistancesArray(graph, startIdx)
        val out = HashMap<Int, Double>(graph.count)
        for (i in 0 until graph.count) {
            val d = dists[i]
            if (d.isFinite()) out[graph.nodeAt(i).id] = d
        }
        return out
    }

    fun shortcutStart(path: GraphPath, playerPos: GraphVec): GraphPath {
        val nodes = path.nodes
        if (nodes.size < 2) return path
        val first = nodes[0]
        val second = nodes[1]
        val direct = second.position.distance(playerPos)
        val firstEdge = first.neighbours[second.id] ?: return path
        val around = first.position.distance(playerPos) + firstEdge
        return if (direct < around) {
            GraphPath(nodes.drop(1), (path.distance - firstEdge).coerceAtLeast(0.0) + direct)
        } else {
            GraphPath(nodes, path.distance + first.position.distance(playerPos))
        }
    }

    private fun reconstructPath(graph: IslandGraph, parent: IntArray, goalIdx: Int, totalDistance: Double): GraphPath {
        var length = 0
        var cur = goalIdx
        while (cur != -1) {
            length++
            cur = parent[cur]
        }
        val route = ArrayList<IslandGraphNode>(length)
        val indices = IntArray(length)
        cur = goalIdx
        for (i in length - 1 downTo 0) {
            indices[i] = cur
            cur = parent[cur]
        }
        for (i in 0 until length) route.add(graph.nodeAt(indices[i]))
        return GraphPath(route, totalDistance)
    }
}
