package dev.gsm.features.general.navigation

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal enum class WalkMove { WALK, CLIMB, SWIM, LEAP, FALL }

internal data class WalkCell(val x: Int, val y: Int, val z: Int, val move: WalkMove = WalkMove.WALK, val mustPass: Boolean = false)

internal class WalkFinder(private val probe: WalkProbe, private val profile: MovementProfile) {
    private val kinds = Long2ByteOpenHashMap().apply { defaultReturnValue(-1) }

    private val floors = Long2ByteOpenHashMap().apply { defaultReturnValue(UNKNOWN_FLOOR) }
    private val indexOf = Long2IntOpenHashMap().apply { defaultReturnValue(-1) }
    private var xs = IntArray(1024)
    private var ys = IntArray(1024)
    private var zs = IntArray(1024)
    private var cost = DoubleArray(1024)
    private var parent = IntArray(1024)
    private var moves = ByteArray(1024)
    private var closed = BooleanArray(1024)
    private var count = 0
    private val heap = Heap()

    private var budget = Int.MAX_VALUE
    private var goalX = 0
    private var goalY = 0
    private var goalZ = 0

    fun kind(x: Int, y: Int, z: Int): CellKind {
        val key = key(x, y, z)
        val cached = kinds.get(key).toInt()
        if (cached >= 0) return KINDS[cached]
        val kind = probe.cell(x, y, z)
        kinds.put(key, kind.ordinal.toByte())
        return kind
    }

    fun startSearch(expansions: Int) {
        budget = expansions
        kinds.clear()
        floors.clear()
        probe.refresh()
    }

    fun clear(x: Int, y: Int, z: Int): Boolean {
        val feet = kind(x, y, z)
        if (!feet.holdsFeet || !kind(x, y + 1, z).passable) return false
        return feet != CellKind.LOW_SOLID || kind(x, y + 2, z).passable
    }

    fun standable(x: Int, y: Int, z: Int): Boolean = !floorAt(x, y, z).isNaN()

    fun floorAt(x: Int, y: Int, z: Int): Double {
        val key = key(x, y, z)
        val cached = floors.get(key)
        if (cached != UNKNOWN_FLOOR) return if (cached == NO_FLOOR) Double.NaN else y + cached / 10.0
        val floor = findFloor(x, y, z)
        floors.put(key, if (floor.isNaN()) NO_FLOOR else Math.round((floor - y) * 10).toByte())
        return floor
    }

    private fun findFloor(x: Int, y: Int, z: Int): Double {
        if (!clear(x, y, z)) return Double.NaN
        return when (kind(x, y, z)) {
            CellKind.LOW_SOLID -> y + 0.5
            CellKind.THIN_FLOOR -> y + 0.1
            CellKind.CLIMB, CellKind.WATER -> y.toDouble()
            else -> when (kind(x, y - 1, z)) {
                CellKind.SOLID, CellKind.CLIMB -> y.toDouble()
                CellKind.TALL_SOLID -> if (kind(x, y + 2, z).passable) y + 0.5 else Double.NaN
                else -> Double.NaN
            }
        }
    }

    fun snap(x: Int, headY: Int, z: Int, maxDrop: Int = SNAP_DROP): WalkCell? {
        for (dy in SNAP_ORDER) {
            if (dy < -maxDrop) continue
            if (standable(x, headY + dy, z)) return WalkCell(x, headY + dy, z)
        }
        for (d in 0 until 8) {
            for (dy in SNAP_NEAR) {
                val nx = x + DIR_X[d]
                val nz = z + DIR_Z[d]
                if (standable(nx, headY + dy, nz)) return WalkCell(nx, headY + dy, nz)
            }
        }
        return null
    }

    fun find(from: WalkCell, to: WalkCell, maxExpanded: Int = Int.MAX_VALUE, nearEnough: Boolean = false, pad: Int = PAD): List<WalkCell>? {
        if (from.x == to.x && from.y == to.y && from.z == to.z) return listOf(from.copy(move = WalkMove.WALK))
        goalX = to.x
        goalY = to.y
        goalZ = to.z
        val minX = min(from.x, to.x) - pad
        val maxX = max(from.x, to.x) + pad
        val minY = min(from.y, to.y) - pad
        val maxY = max(from.y, to.y) + pad
        val minZ = min(from.z, to.z) - pad
        val maxZ = max(from.z, to.z) + pad
        val maxDrop = max(profile.maxSafeDrop, from.y - to.y + 1)

        indexOf.clear()
        heap.clear()
        count = 0
        open(from.x, from.y, from.z, -1, 0.0, WalkMove.WALK)

        var expanded = 0
        val limit = min(maxExpanded, budget)
        while (heap.size > 0 && expanded < limit) {
            val current = heap.pop()
            if (closed[current]) continue
            closed[current] = true
            expanded++
            budget--
            val x = xs[current]
            val y = ys[current]
            val z = zs[current]
            if (reached(x, y, z, nearEnough)) return trace(current)
            if (x !in minX..maxX || y !in minY..maxY || z !in minZ..maxZ) continue
            expand(current, x, y, z, maxDrop)
        }
        return null
    }

    private fun reached(x: Int, y: Int, z: Int, nearEnough: Boolean): Boolean {
        if (x == goalX && y == goalY && z == goalZ) return true
        if (!nearEnough) return false
        val dx = x - goalX
        val dz = z - goalZ
        return dx * dx + dz * dz <= 5 && abs(y - goalY) <= 2
    }

    private fun expand(current: Int, x: Int, y: Int, z: Int, maxDrop: Int) {
        val here = floorAt(x, y, z)
        if (here.isNaN()) return
        val hereKind = kind(x, y, z)
        val base = cost[current]
        for (d in 0 until 4) {
            val dx = DIR_X[d]
            val dz = DIR_Z[d]
            val nx = x + dx
            val nz = z + dz
            if (!crosses(x, y, z, nx, y, nz)) continue
            val landing = stepTo(x, y, z, here, nx, nz, maxDrop)
            if (landing != NO_STEP && !settled(nx, landing, nz)) {
                val there = floorAt(nx, landing, nz)
                val rise = there - here
                val move = when {
                    kind(nx, landing, nz) == CellKind.WATER -> if (abs(landing - y) > 1) WalkMove.FALL else WalkMove.WALK
                    rise < -LONG_FALL -> WalkMove.FALL
                    else -> WalkMove.WALK
                }
                val vertical = when {
                    rise > STEP_HEIGHT -> 0.6 + rise * 0.4
                    rise < -STEP_HEIGHT -> 0.2 - rise * 0.2
                    else -> 0.0
                }
                relax(nx, landing, nz, current, base + 1.0 + vertical + penalty(nx, landing, nz), move)
            }
            if (landing == NO_STEP || landing < y - 1) leap(current, x, y, z, here, dx, dz, base)
        }
        for (d in 4 until 8) {
            val nx = x + DIR_X[d]
            val nz = z + DIR_Z[d]
            if (settled(nx, y, nz) || !clear(nx, y, z) || !clear(x, y, nz) || !clear(nx, y, nz)) continue
            val there = floorAt(nx, y, nz)
            if (there.isNaN() || abs(there - here) > STEP_HEIGHT) continue
            if (!crosses(x, y, z, nx, y, nz)) continue
            relax(nx, y, nz, current, base + DIAGONAL + penalty(nx, y, nz), WalkMove.WALK)
        }
        if (hereKind == CellKind.CLIMB) {
            if (kind(x, y + 1, z).let { it == CellKind.CLIMB || it == CellKind.OPEN } && kind(x, y + 2, z).passable) {
                relax(x, y + 1, z, current, base + 1.4, WalkMove.CLIMB)
            }
        }
        if (kind(x, y - 1, z) == CellKind.CLIMB) relax(x, y - 1, z, current, base + 1.2, WalkMove.CLIMB)
        if (hereKind == CellKind.WATER) {
            if (kind(x, y + 1, z) == CellKind.WATER && kind(x, y + 2, z).passable) relax(x, y + 1, z, current, base + 1.4, WalkMove.SWIM)
        }
        if (hereKind == CellKind.WATER && kind(x, y - 1, z) == CellKind.WATER) relax(x, y - 1, z, current, base + 1.8, WalkMove.SWIM)
    }

    fun step(x: Int, y: Int, z: Int, nx: Int, nz: Int): Int? =
        floorAt(x, y, z).takeIf { !it.isNaN() }?.let { stepTo(x, y, z, it, nx, nz, WALK_DROP) }?.takeIf { it != NO_STEP }

    private fun stepTo(x: Int, y: Int, z: Int, here: Double, nx: Int, nz: Int, maxDrop: Int): Int {
        if (kind(nx, y, nz).let { it == CellKind.WATER || it == CellKind.CLIMB } && clear(nx, y, nz)) return y
        for (rise in profile.maxJumpBlocks + 1 downTo 1) {
            val ny = y + rise
            val there = floorAt(nx, ny, nz)
            if (there.isNaN() || there - here > profile.jumpPeakHeight) continue
            if (headroom(x, y, z, there)) return ny
        }
        if (!clear(nx, y, nz)) return NO_STEP
        if (standable(nx, y, nz)) return y
        for (drop in 1..maxDrop) {
            val ny = y - drop
            if (standable(nx, ny, nz)) return ny
            if (!kind(nx, ny, nz).passable) return NO_STEP
        }
        if (maxDrop > WALK_DROP) {
            for (drop in maxDrop + 1..WATER_DROP) {
                val kind = kind(nx, y - drop, nz)
                if (kind == CellKind.WATER) return y - drop
                if (!kind.passable) return NO_STEP
            }
        }
        return NO_STEP
    }

    private fun headroom(x: Int, y: Int, z: Int, feet: Double): Boolean {
        val top = floor(feet + BODY_HEIGHT - 1e-3).toInt()
        for (cy in y + 2..top) if (!kind(x, cy, z).passable) return false
        return true
    }

    private fun leap(current: Int, x: Int, y: Int, z: Int, here: Double, dx: Int, dz: Int, base: Double) {
        if (kind(x, y, z) == CellKind.WATER || !kind(x, y + 2, z).passable) return
        for (reach in 1..MAX_LEAP) {
            val nx = x + dx * reach
            val nz = z + dz * reach
            if (!kind(nx, y + 1, nz).passable || !kind(nx, y + 2, nz).passable) return
            if (reach > 1) {
                for (rise in 1 downTo -2) {
                    if (rise == 1 && reach > MAX_LEAP - 1) continue
                    val there = floorAt(nx, y + rise, nz)
                    if (there.isNaN()) continue
                    if (there - here <= 1.0 && (rise >= 0 || kind(nx, y, nz).passable)) {
                        relax(nx, y + rise, nz, current, base + LEAP_COST + reach * 2, WalkMove.LEAP)
                        return
                    }
                }
            }
            if (!kind(nx, y, nz).passable) return
        }
    }

    private fun crosses(x: Int, y: Int, z: Int, nx: Int, ny: Int, nz: Int): Boolean {
        if (!edged(x, y, z) && !edged(nx, ny, nz)) return true
        for (height in CROSS_HEIGHTS) {
            if (!probe.canSee(GraphVec(x + 0.5, y + height, z + 0.5), GraphVec(nx + 0.5, ny + height, nz + 0.5))) return false
        }
        return true
    }

    fun edged(x: Int, y: Int, z: Int): Boolean = kind(x, y, z) == CellKind.EDGED || kind(x, y + 1, z) == CellKind.EDGED

    private fun penalty(x: Int, y: Int, z: Int): Double {
        var total = 0.0
        if (kind(x, y, z) == CellKind.WATER) total += if (kind(x, y + 1, z) == CellKind.WATER) 1.4 else 0.7
        for (d in 0 until 4) {
            val nx = x + DIR_X[d]
            val nz = z + DIR_Z[d]
            val side = kind(nx, y, nz)
            total += when {
                side == CellKind.HAZARD || kind(nx, y - 1, nz) == CellKind.HAZARD -> 2.0
                !clear(nx, y, nz) -> if (standable(nx, y + 1, nz)) 0.05 else WALL_COST
                side.passable && kind(nx, y - 1, nz).passable && kind(nx, y - 2, nz).passable && kind(nx, y - 3, nz).passable -> LEDGE_COST
                else -> 0.0
            }
        }
        return total
    }

    private fun settled(x: Int, y: Int, z: Int): Boolean = indexOf.get(key(x, y, z)).let { it >= 0 && closed[it] }

    private fun relax(x: Int, y: Int, z: Int, from: Int, newCost: Double, move: WalkMove) {
        val existing = indexOf.get(key(x, y, z))
        if (existing < 0) {
            open(x, y, z, from, newCost, move)
        } else if (!closed[existing] && newCost < cost[existing]) {
            cost[existing] = newCost
            parent[existing] = from
            moves[existing] = move.ordinal.toByte()
            heap.push(existing, newCost + estimate(x, y, z))
        }
    }

    private fun open(x: Int, y: Int, z: Int, from: Int, newCost: Double, move: WalkMove) {
        if (count == xs.size) grow()
        val index = count++
        xs[index] = x
        ys[index] = y
        zs[index] = z
        cost[index] = newCost
        parent[index] = from
        moves[index] = move.ordinal.toByte()
        closed[index] = false
        indexOf.put(key(x, y, z), index)
        heap.push(index, newCost + estimate(x, y, z))
    }

    private fun grow() {
        val next = xs.size * 2
        xs = xs.copyOf(next)
        ys = ys.copyOf(next)
        zs = zs.copyOf(next)
        cost = cost.copyOf(next)
        parent = parent.copyOf(next)
        moves = moves.copyOf(next)
        closed = closed.copyOf(next)
    }

    private fun estimate(x: Int, y: Int, z: Int): Double {
        val dx = abs(x - goalX)
        val dz = abs(z - goalZ)
        val dy = goalY - y
        val flat = max(dx, dz) + (DIAGONAL - 1.0) * min(dx, dz)
        return (flat + if (dy > 0) dy * 0.4 else -dy * 0.2) * ESTIMATE_WEIGHT
    }

    private fun trace(goal: Int): List<WalkCell> {
        val out = ArrayList<WalkCell>()
        var at = goal
        while (at >= 0) {
            out.add(WalkCell(xs[at], ys[at], zs[at], MOVES[moves[at].toInt()]))
            at = parent[at]
        }
        out.reverse()
        return out
    }

    private class Heap {
        private var nodes = IntArray(512)
        private var keys = DoubleArray(512)
        var size = 0
            private set

        fun clear() {
            size = 0
        }

        fun push(node: Int, key: Double) {
            if (size == nodes.size) {
                nodes = nodes.copyOf(size * 2)
                keys = keys.copyOf(size * 2)
            }
            var i = size++
            while (i > 0) {
                val up = (i - 1) ushr 1
                if (key >= keys[up]) break
                nodes[i] = nodes[up]
                keys[i] = keys[up]
                i = up
            }
            nodes[i] = node
            keys[i] = key
        }

        fun pop(): Int {
            val result = nodes[0]
            val last = --size
            if (last == 0) return result
            val node = nodes[last]
            val key = keys[last]
            var i = 0
            while (i < last ushr 1) {
                var child = i * 2 + 1
                if (child + 1 < last && keys[child + 1] < keys[child]) child++
                if (key <= keys[child]) break
                nodes[i] = nodes[child]
                keys[i] = keys[child]
                i = child
            }
            nodes[i] = node
            keys[i] = key
            return result
        }
    }

    companion object {
        const val BODY_HEIGHT = 1.8
        const val STEP_HEIGHT = 0.6
        const val LONG_FALL = 3.01
        private const val WALK_DROP = 3
        private const val PAD = 14
        private const val SNAP_DROP = 5
        private const val WATER_DROP = 24
        private const val MAX_LEAP = 4
        private const val UNKNOWN_FLOOR: Byte = -1
        private const val NO_FLOOR: Byte = -2
        private const val NO_STEP = Int.MIN_VALUE
        private const val WALL_COST = 0.35
        private const val LEDGE_COST = 0.3
        private const val LEAP_COST = 5.0
        private const val ESTIMATE_WEIGHT = 1.15
        private val DIAGONAL = sqrt(2.0)
        private val CROSS_HEIGHTS = doubleArrayOf(0.65, 1.5)
        private val SNAP_ORDER = intArrayOf(-1, 0, -2, 1, -3, -4, -5)
        private val SNAP_NEAR = intArrayOf(-1, 0, -2)
        private val DIR_X = intArrayOf(1, -1, 0, 0, 1, 1, -1, -1)
        private val DIR_Z = intArrayOf(0, 0, 1, -1, 1, -1, 1, -1)
        private val KINDS = CellKind.entries.toTypedArray()
        private val MOVES = WalkMove.entries.toTypedArray()

        private fun key(x: Int, y: Int, z: Int): Long =
            ((x.toLong() and 0x3FFFFFF) shl 38) or ((z.toLong() and 0x3FFFFFF) shl 12) or (y.toLong() and 0xFFF)
    }
}
