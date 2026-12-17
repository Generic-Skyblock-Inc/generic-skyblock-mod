package dev.gsm.features.dungeons

import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import net.minecraft.util.Mth
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

internal object RoomPuzzleLogic {
    enum class RoomPuzzle { BOULDER, CREEPER_BEAMS, ICE_FILL, TELEPORT_MAZE, WATER_BOARD }

    private val puzzleCores = mapOf(
        RoomPuzzle.BOULDER to listOf(-1129249963, 1047612794, 1280589896, -609854937),
        RoomPuzzle.CREEPER_BEAMS to listOf(1264110624, 866773091, -1655263707),
        RoomPuzzle.ICE_FILL to listOf(-1871216735, 72131612, -1404774853, -1936614296, 1408903757, 1631109472),
        RoomPuzzle.TELEPORT_MAZE to listOf(799715466),
        RoomPuzzle.WATER_BOARD to listOf(379499781, -1229365170, -589525429),
    ).flatMap { (puzzle, cores) -> cores.map { it to puzzle } }.toMap()

    fun puzzleForCore(hash: Int): RoomPuzzle? = puzzleCores[hash]

    private fun resource(name: String): String =
        checkNotNull(RoomPuzzleLogic::class.java.getResourceAsStream("/assets/gsm/puzzles/$name")) { "Missing puzzle data $name" }
            .use { it.readBytes().decodeToString() }

    val waterSolutions: Map<String, Map<String, Map<String, Map<String, List<Double>>>>> by lazy {
        JsonFiles.compactJson.decodeFromString(resource("water-solutions.json"))
    }
    val boulderSolutions: Map<String, List<List<Int>>> by lazy { JsonFiles.compactJson.decodeFromString(resource("boulder-solutions.json")) }
    val beamPairs: List<Pair<RoomPos, RoomPos>> by lazy {
        JsonFiles.compactJson.decodeFromString<List<List<Int>>>(resource("creeper-beams-solutions.json")).map {
            RoomPos(it[0], it[1], it[2]) to RoomPos(it[3], it[4], it[5])
        }
    }
    val iceFillFloors: IceFillFloors by lazy { JsonFiles.compactJson.decodeFromString(resource("ice-fill-floors.json")) }

    enum class Lever(val pos: RoomPos, val solutionKey: String) {
        COAL(RoomPos(20, 61, 10), "coal_block"),
        GOLD(RoomPos(20, 61, 15), "gold_block"),
        QUARTZ(RoomPos(20, 61, 20), "quartz_block"),
        DIAMOND(RoomPos(10, 61, 20), "diamond_block"),
        EMERALD(RoomPos(10, 61, 15), "emerald_block"),
        CLAY(RoomPos(10, 61, 10), "hardened_clay"),
        WATER(RoomPos(15, 60, 5), "water"),
    }

    private val woolSlots = listOf(RoomPos(15, 56, 19), RoomPos(15, 56, 18), RoomPos(15, 56, 17), RoomPos(15, 56, 16), RoomPos(15, 56, 15))

    fun waterPattern(blockAt: (RoomPos) -> String): Int? = when {
        blockAt(RoomPos(14, 77, 27)) == "minecraft:terracotta" -> 0
        blockAt(RoomPos(16, 78, 27)) == "minecraft:emerald_block" -> 1
        blockAt(RoomPos(14, 78, 27)) == "minecraft:diamond_block" -> 2
        blockAt(RoomPos(14, 78, 27)) == "minecraft:quartz_block" -> 3
        else -> null
    }

    fun extendedWool(blockAt: (RoomPos) -> String): String? =
        woolSlots.indices.filter { !RoomIdentity.isAir(blockAt(woolSlots[it])) }.joinToString("").takeIf { it.length == 3 }

    fun waterSolution(optimized: Boolean, pattern: Int, wool: String): Map<Lever, List<Double>> {
        val times = waterSolutions[optimized.toString()]?.get(pattern.toString())?.get(wool).orEmpty()
        return Lever.entries.mapNotNull { lever -> times[lever.solutionKey]?.let { lever to it } }.toMap()
    }

    data class LeverLabel(val lever: Lever, val line: Int, val text: String, val ready: Boolean)

    class WaterBoardRun(private val solution: Map<Lever, List<Double>>) {
        private val flips = mutableMapOf<Lever, Int>()
        private var openedAt: Long? = null

        val solved get() = solution.isNotEmpty()

        fun flipped(lever: Lever, tick: Long) {
            if (lever == Lever.WATER && openedAt == null) openedAt = tick
            flips[lever] = flips(lever) + 1
        }

        fun labels(tick: Long): List<LeverLabel> = solution.flatMap { (lever, times) ->
            val done = flips(lever)
            times.drop(done).mapIndexed { index, seconds ->
                val delay = (seconds * 20).toInt()
                val opened = openedAt
                val remaining = if (opened == null) delay else (opened + delay - tick).toInt()
                when {
                    remaining <= 0 -> LeverLabel(lever, done + index, "CLICK ME!", true)
                    opened == null -> LeverLabel(lever, done + index, "${seconds}s", false)
                    else -> LeverLabel(lever, done + index, String.format(Locale.ROOT, "%.1fs", remaining / 20.0), false)
                }
            }
        }

        fun nextLevers(): List<Lever> = solution
            .flatMap { (lever, times) -> times.drop(flips(lever)).map { lever to it } }
            .sortedWith(compareBy({ it.second != 0.0 }, { if (it.second == 0.0) it.first.ordinal else Int.MAX_VALUE }, { it.second }))
            .map { it.first }

        private fun flips(lever: Lever) = flips[lever] ?: 0
    }

    val mazePads = listOf(
        RoomPos(4, 69, 12), RoomPos(4, 69, 6), RoomPos(10, 69, 12), RoomPos(10, 69, 6),
        RoomPos(4, 69, 20), RoomPos(4, 69, 14), RoomPos(10, 69, 20), RoomPos(10, 69, 14),
        RoomPos(4, 69, 28), RoomPos(4, 69, 22), RoomPos(10, 69, 28), RoomPos(10, 69, 22),
        RoomPos(12, 69, 28), RoomPos(12, 69, 22), RoomPos(18, 69, 28), RoomPos(18, 69, 22),
        RoomPos(20, 69, 28), RoomPos(20, 69, 22), RoomPos(26, 69, 28), RoomPos(26, 69, 22),
        RoomPos(26, 69, 20), RoomPos(26, 69, 14), RoomPos(20, 69, 20), RoomPos(20, 69, 14),
        RoomPos(26, 69, 12), RoomPos(26, 69, 6), RoomPos(20, 69, 12), RoomPos(20, 69, 6),
        RoomPos(15, 69, 14), RoomPos(15, 69, 12),
    )
    private const val MAZE_PAD_GROUP = 4
    private const val MAZE_ARRIVAL_Y = 69.5
    private const val MAZE_SIGHT_RANGE = 32.0
    private val mazeEndPads = 28..29

    class TeleportMaze(val pads: List<RoomPos>) {
        private val visitedPads = mutableSetOf<RoomPos>()
        val visited: Set<RoomPos> get() = visitedPads
        var likely: List<RoomPos> = emptyList()
            private set
        var best: RoomPos? = null
            private set

        fun teleported(to: Vec3, yaw: Float, pitch: Float, previousBox: AABB) {
            if (to.x % 0.5 != 0.0 || to.y != MAZE_ARRIVAL_Y || to.z % 0.5 != 0.0) return
            val arrival = AABB.unitCubeFromLowerCorner(to).inflate(1.0, 0.0, 1.0)
            val departure = previousBox.inflate(1.0, 0.0, 1.0)
            val current = pads.firstOrNull { it.box.intersects(arrival) } ?: return
            if (current.box.intersects(departure)) return
            pads.filterTo(visitedPads) { it.box.intersects(arrival) || departure.intersects(it.box) }
            if (likely.isEmpty()) likely = pads
            likely = likely.filter {
                it !in visitedPads &&
                    interceptsXZ(AABB(it.x.toDouble(), it.y.toDouble(), it.z.toDouble(), it.x + 1.0, it.y + 4.0, it.z + 1.0)
                        .inflate(0.75, 0.0, 0.75), MAZE_SIGHT_RANGE, to, yaw, pitch) &&
                    !it.box.inflate(0.5, 0.0, 0.5).intersects(previousBox)
            }
            val index = pads.indexOf(current)
            if (index in mazeEndPads) {
                best = null
                return
            }
            val groupStart = index / MAZE_PAD_GROUP * MAZE_PAD_GROUP
            if (groupStart + MAZE_PAD_GROUP > pads.size) return
            val candidates = pads.subList(groupStart, groupStart + MAZE_PAD_GROUP).filter { it != current && it !in visitedPads }
            best = candidates.firstOrNull { it in likely } ?: candidates.minByOrNull {
                val angle = (atan2(it.center.z - to.z, it.center.x - to.x) * 180.0 / Math.PI).toFloat() - 90f
                abs(Mth.wrapDegrees(angle - yaw))
            }
        }
    }

    fun interceptsXZ(box: AABB, range: Double, origin: Vec3, yaw: Float, pitch: Float): Boolean {
        val goal = origin.add(look(yaw, pitch).scale(range))
        return inZ(atX(origin, goal, box.minX), box) || inZ(atX(origin, goal, box.maxX), box) ||
            inX(atZ(origin, goal, box.minZ), box) || inX(atZ(origin, goal, box.maxZ), box)
    }

    private fun look(yaw: Float, pitch: Float): Vec3 {
        val horizontal = -cos(-pitch * Mth.DEG_TO_RAD).toDouble()
        return Vec3(
            sin(-yaw * Mth.DEG_TO_RAD - Mth.PI) * horizontal,
            sin(-pitch * Mth.DEG_TO_RAD).toDouble(),
            cos(-yaw * Mth.DEG_TO_RAD - Mth.PI) * horizontal,
        )
    }

    private fun inX(point: Vec3?, box: AABB) = point != null && point.x >= box.minX && point.x <= box.maxX

    private fun inZ(point: Vec3?, box: AABB) = point != null && point.z >= box.minZ && point.z <= box.maxZ

    private fun atX(from: Vec3, to: Vec3, x: Double): Vec3? {
        val dx = to.x - from.x
        if (dx * dx < 1e-8) return null
        val t = (x - from.x) / dx
        return if (t in 0.0..1.0) from.lerp(to, t) else null
    }

    private fun atZ(from: Vec3, to: Vec3, z: Double): Vec3? {
        val dz = to.z - from.z
        if (dz * dz < 1e-8) return null
        val t = (z - from.z) / dz
        return if (t in 0.0..1.0) from.lerp(to, t) else null
    }

    data class Beam(val index: Int, val first: RoomPos, val second: RoomPos)

    fun activeBeams(isLantern: (RoomPos) -> Boolean): List<Beam> {
        val used = mutableSetOf<RoomPos>()
        val beams = mutableListOf<Beam>()
        for ((index, pair) in beamPairs.withIndex()) {
            val (first, second) = pair
            if (first in used || second in used || !isLantern(first) || !isLantern(second)) continue
            used += first
            used += second
            beams += Beam(index, first, second)
        }
        return beams
    }

    data class BoulderStep(val box: RoomPos, val click: RoomPos)

    private const val BOULDER_Y = 66
    private const val BOULDER_CLICK_Y = 65

    fun boulderLayout(blockAt: (RoomPos) -> String): String = buildString {
        for (z in 24 downTo 9 step 3) for (x in 24 downTo 6 step 3) {
            append(if (RoomIdentity.isAir(blockAt(RoomPos(x, BOULDER_Y, z)))) '0' else '1')
        }
    }

    fun boulderSteps(layout: String): List<BoulderStep>? = boulderSolutions[layout]?.map {
        BoulderStep(RoomPos(it[0], BOULDER_CLICK_Y, it[1]), RoomPos(it[2], BOULDER_CLICK_Y, it[3]))
    }

    @Serializable
    data class IceFillFloors(
        val identifier: List<List<List<RoomPos>>>,
        val easy: List<List<List<RoomPos>>>,
        val hard: List<List<List<RoomPos>>>,
    )

    fun iceFillRoute(optimized: Boolean, blockAt: (RoomPos) -> String): List<RoomPos> {
        val floors = iceFillFloors
        val patterns = if (optimized) floors.hard else floors.easy
        return floors.identifier.indices.flatMap { floor ->
            val pattern = floors.identifier[floor].indexOfFirst { (open, filled) -> RoomIdentity.isAir(blockAt(open)) && !RoomIdentity.isAir(blockAt(filled)) }
            if (pattern < 0) emptyList() else patterns[floor][pattern]
        }
    }
}
