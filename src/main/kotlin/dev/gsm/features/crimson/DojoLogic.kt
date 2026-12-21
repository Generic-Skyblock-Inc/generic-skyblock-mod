package dev.gsm.features.crimson

import dev.gsm.util.formatInteger
import dev.gsm.util.stripFormatting
import net.minecraft.world.phys.Vec3
import java.util.Locale

internal enum class DojoChallenge(val label: String) {
    FORCE("Force"), STAMINA("Stamina"), MASTERY("Mastery"), DISCIPLINE("Discipline"),
    SWIFTNESS("Swiftness"), CONTROL("Control"), TENACITY("Tenacity");

    companion object {
        fun fromLabel(label: String): DojoChallenge? = entries.firstOrNull { it.label.equals(label, ignoreCase = true) }
    }
}

internal class DojoSession {
    sealed interface Change {
        data class Started(val challenge: DojoChallenge) : Change
        data object Ended : Change
    }

    var challenge: DojoChallenge? = null
        private set

    fun onChat(raw: String): Change? {
        val line = stripFormatting(raw).trim()
        if (line == ARENA_ENTRY || ending.matches(line)) {
            val wasActive = challenge != null
            challenge = null
            return if (wasActive) Change.Ended else null
        }
        val label = objective.matchEntire(line)?.groupValues?.get(1) ?: return null
        val next = DojoChallenge.fromLabel(label) ?: return null
        if (next == challenge) return null
        challenge = next
        return Change.Started(next)
    }

    fun reset() {
        challenge = null
    }

    private companion object {
        const val ARENA_ENTRY = "[NPC] Master Tao: Ahhh, here we go! Let's get you into the Arena."
        val objective = Regex("""Test of (\w+) OBJECTIVES""")
        val ending = Regex("""CHALLENGE (?:COMPLETED|FAILED)""")
    }
}

internal class ForceTimers {
    private val expiries = mutableMapOf<Int, Long>()

    fun observe(ids: Collection<Int>, nowMs: Long) {
        expiries.keys.retainAll(ids.toSet())
        for (id in ids) expiries.putIfAbsent(id, nowMs + LIFETIME_MS)
    }

    fun hit(id: Int, nowMs: Long) {
        if (id in expiries) expiries[id] = nowMs + LIFETIME_MS
    }

    fun remainingMs(id: Int, nowMs: Long): Long? = expiries[id]?.let { (it - nowMs).coerceAtLeast(0) }

    fun clear() = expiries.clear()

    companion object {
        const val LIFETIME_MS = 10_100L

        fun isNegative(name: String): Boolean = '-' in stripFormatting(name)
    }
}

internal enum class DisciplineSword(val itemId: String, val material: String, val color: Int) {
    WOOD("WOOD_SWORD", "Wood", 0xFFA52A2A.toInt()),
    IRON("IRON_SWORD", "Iron", 0xFFC0C0C0.toInt()),
    GOLD("GOLD_SWORD", "Gold", 0xFFFFD700.toInt()),
    DIAMOND("DIAMOND_SWORD", "Diamond", 0xFF00FFFF.toInt());

    fun matches(zombieName: String): Boolean =
        stripFormatting(zombieName).trim().split(' ').lastOrNull().equals(material, ignoreCase = true)

    companion object {
        fun forItem(itemId: String?): DisciplineSword? = entries.firstOrNull { it.itemId == itemId }

        fun forZombieName(zombieName: String): DisciplineSword? = entries.firstOrNull { it.matches(zombieName) }
    }
}

internal data class GridPos(val x: Int, val y: Int, val z: Int) {
    fun center(): Vec3 = Vec3(x + 0.5, y + 0.5, z + 0.5)
}

internal class WoolTracker {
    data class Seen(val position: GridPos, val firstSeenMs: Long)

    private val seen = linkedMapOf<GridPos, Long>()

    val ordered: List<Seen> get() = seen.map { (position, at) -> Seen(position, at) }

    fun update(present: Set<GridPos>, nowMs: Long) {
        seen.keys.retainAll(present)
        for (position in present) seen.putIfAbsent(position, nowMs)
    }

    fun clear() = seen.clear()
}

internal object MasteryTiming {
    const val BLOCK_LIFETIME_MS = 6_550L
    private const val ARROW_BLOCKS_PER_SECOND = 60.0

    fun shootInMs(firstSeenMs: Long, nowMs: Long, pingMs: Int, distance: Double): Long {
        val travelMs = (distance * 1000.0 / ARROW_BLOCKS_PER_SECOND).toLong()
        return (firstSeenMs + BLOCK_LIFETIME_MS - pingMs - travelMs - nowMs).coerceAtLeast(0)
    }
}

internal enum class HoleDirection { POSITIVE_X, NEGATIVE_X, POSITIVE_Z, NEGATIVE_Z, NEW }

internal data class WallHole(val minX: Int, val minY: Int, val minZ: Int, val maxX: Int, val maxY: Int, val maxZ: Int) {
    fun shifted(dx: Int, dz: Int) = copy(minX = minX + dx, maxX = maxX + dx, minZ = minZ + dz, maxZ = maxZ + dz)
}

internal data class TrackedHole(val hole: WallHole, val direction: HoleDirection) {
    fun isIncoming(playerX: Double, playerZ: Double): Boolean = when (direction) {
        HoleDirection.POSITIVE_X -> playerX > hole.maxX
        HoleDirection.NEGATIVE_X -> playerX < hole.minX
        HoleDirection.POSITIVE_Z -> playerZ > hole.maxZ
        HoleDirection.NEGATIVE_Z -> playerZ < hole.minZ
        HoleDirection.NEW -> true
    }
}

internal object StaminaWalls {
    const val HALF_SIZE = 15
    const val WALL_HEIGHT = 5
    private const val MIN_WALL_LENGTH = 13

    private enum class Axis { X, Z }

    private data class Wall(val axis: Axis, val fixed: Int, val from: Int, val to: Int)

    fun findHoles(centerX: Int, baseY: Int, centerZ: Int, solid: (Int, Int, Int) -> Boolean): List<WallHole> {
        val floorY = baseY + 1
        val range = -HALF_SIZE until HALF_SIZE
        val walls = buildList {
            for (dx in range) wallAlong(Axis.Z, centerX + dx, range.map { centerZ + it }) { z -> solid(centerX + dx, floorY, z) }?.let(::add)
            for (dz in range) wallAlong(Axis.X, centerZ + dz, range.map { centerX + it }) { x -> solid(x, floorY, centerZ + dz) }?.let(::add)
        }
        return walls.flatMap { holesIn(it, floorY, solid) }
    }

    fun track(previous: List<TrackedHole>, current: List<WallHole>): List<TrackedHole> {
        val before = previous.associateBy(TrackedHole::hole)
        return current.map { hole ->
            val direction = before[hole]?.direction ?: when {
                hole.shifted(-1, 0) in before -> HoleDirection.POSITIVE_X
                hole.shifted(1, 0) in before -> HoleDirection.NEGATIVE_X
                hole.shifted(0, -1) in before -> HoleDirection.POSITIVE_Z
                hole.shifted(0, 1) in before -> HoleDirection.NEGATIVE_Z
                else -> HoleDirection.NEW
            }
            TrackedHole(hole, direction)
        }
    }

    private fun wallAlong(axis: Axis, fixed: Int, coordinates: List<Int>, isSolid: (Int) -> Boolean): Wall? {
        val filled = coordinates.filter(isSolid)
        if (filled.size < MIN_WALL_LENGTH) return null
        return Wall(axis, fixed, filled.min(), filled.max())
    }

    private fun holesIn(wall: Wall, floorY: Int, solid: (Int, Int, Int) -> Boolean): List<WallHole> {
        fun isSolid(along: Int, y: Int) = if (wall.axis == Axis.Z) solid(wall.fixed, y, along) else solid(along, y, wall.fixed)

        val heights = floorY until floorY + WALL_HEIGHT
        val top = heights.lastOrNull { y -> (wall.from..wall.to).any { isSolid(it, y) } } ?: return emptyList()
        val holes = mutableListOf<WallHole>()
        var runStart: Int? = null
        var runMinY = Int.MAX_VALUE
        var runMaxY = Int.MIN_VALUE
        fun closeRun(end: Int) {
            val start = runStart ?: return
            holes += if (wall.axis == Axis.Z) WallHole(wall.fixed, runMinY, start, wall.fixed, runMaxY, end)
            else WallHole(start, runMinY, wall.fixed, end, runMaxY, wall.fixed)
            runStart = null
            runMinY = Int.MAX_VALUE
            runMaxY = Int.MIN_VALUE
        }
        for (along in wall.from..wall.to) {
            val air = (floorY..top).filterNot { isSolid(along, it) }
            if (air.isEmpty()) {
                closeRun(along - 1)
                continue
            }
            if (runStart == null) runStart = along
            runMinY = minOf(runMinY, air.first())
            runMaxY = maxOf(runMaxY, air.last())
        }
        closeRun(wall.to)
        return holes
    }
}

internal class ControlPredictor {
    private var lastPosition: Vec3? = null
    private var offset: Vec3? = null
    private var previousOffset: Vec3? = null
    private var sampledAtMs = 0L

    fun sample(position: Vec3, pingMs: Int, nowMs: Long) {
        val last = lastPosition
        lastPosition = position
        if (last == null) return
        val delta = Vec3(position.x - last.x, (position.y - last.y) * VERTICAL_SCALE, position.z - last.z)
        previousOffset = offset
        offset = delta.scale(1.0 + SAMPLE_INTERVAL_MS / 1000.0 + pingMs / 1000.0)
        sampledAtMs = nowMs
    }

    fun sampleLead(position: Vec3, pingMs: Int, nowMs: Long) {
        val last = lastPosition
        lastPosition = position
        if (last == null) return
        val delta = Vec3(position.x - last.x, (position.y - last.y) * VERTICAL_SCALE, position.z - last.z)
        previousOffset = offset
        val leadPing = pingMs.coerceIn(0, MAX_LEAD_PING_MS)
        offset = delta.scale(1.0 + leadPing / SAMPLE_INTERVAL_MS.toDouble())
        sampledAtMs = nowMs
    }

    fun aim(eye: Vec3, nowMs: Long): Vec3? {
        val current = offset ?: return null
        val previous = previousOffset ?: return null
        val progress = ((nowMs - sampledAtMs).toDouble() / SAMPLE_INTERVAL_MS).coerceIn(0.0, 1.0)
        return eye.add(current.scale(progress)).add(previous.scale(1.0 - progress))
    }

    fun clear() {
        lastPosition = null
        offset = null
        previousOffset = null
        sampledAtMs = 0L
    }

    companion object {
        const val SAMPLE_INTERVAL_TICKS = 3
        private const val SAMPLE_INTERVAL_MS = SAMPLE_INTERVAL_TICKS * 50L
        private const val MAX_LEAD_PING_MS = 500
        private const val VERTICAL_SCALE = 0.1
    }
}

internal class FireballPaths {
    data class Path(val from: Vec3, val direction: Vec3)

    private val spawns = mutableMapOf<Int, Vec3>()
    private val ignored = mutableSetOf<Int>()

    fun ignore(ids: Collection<Int>) {
        ignored.addAll(ids)
    }

    fun observe(current: Map<Int, Vec3>): List<Path> {
        spawns.keys.retainAll(current.keys)
        return current.mapNotNull { (id, position) ->
            if (id in ignored) return@mapNotNull null
            val spawn = spawns.getOrPut(id) { position }
            val moved = position.subtract(spawn)
            if (moved.length() <= MIN_TRAVEL) null else Path(position, moved.normalize())
        }
    }

    fun clear() {
        spawns.clear()
        ignored.clear()
    }

    private companion object {
        const val MIN_TRAVEL = 0.02
    }
}

internal object DojoRanks {
    enum class Belt(val label: String, val points: Int) {
        WHITE("white", 0), YELLOW("yellow", 1_000), GREEN("green", 2_000),
        BLUE("blue", 4_000), BROWN("brown", 6_000), BLACK("black", 7_000),
    }

    data class TestRank(val challenge: DojoChallenge, val rank: String, val score: Int)
    data class Summary(val tests: List<TestRank>, val total: Int, val belt: Belt, val next: Belt?) {
        val pointsToNext: Int? get() = next?.let { it.points - total }
    }

    const val MENU_TITLE = "Challenges"

    private val testName = Regex("""Test of (\w+)""")
    private val rankLine = Regex("""Your Rank: (\S+) \((\d+)\)""")

    fun test(itemName: String, lore: List<String>): TestRank? {
        val name = testName.matchEntire(stripFormatting(itemName).trim())?.groupValues?.get(1) ?: return null
        val challenge = DojoChallenge.fromLabel(name) ?: return null
        val match = lore.firstNotNullOfOrNull { rankLine.find(stripFormatting(it)) } ?: return null
        return TestRank(challenge, match.groupValues[1], match.groupValues[2].toIntOrNull() ?: return null)
    }

    fun summary(tests: List<TestRank>): Summary? {
        if (tests.isEmpty()) return null
        val total = tests.sumOf(TestRank::score)
        val belt = Belt.entries.last { total >= it.points }
        return Summary(tests.sortedBy { it.challenge.ordinal }, total, belt, Belt.entries.getOrNull(belt.ordinal + 1))
    }

    fun lines(summary: Summary): List<String> = buildList {
        for (test in summary.tests) add("${test.challenge.label.lowercase(Locale.ROOT)}: ${test.rank} (${formatInteger(test.score)})")
        add("total: ${formatInteger(summary.total)}, ${summary.belt.label} belt")
        val next = summary.next
        val needed = summary.pointsToNext
        if (next != null && needed != null) add("${next.label} belt in ${formatInteger(needed)}")
    }
}
