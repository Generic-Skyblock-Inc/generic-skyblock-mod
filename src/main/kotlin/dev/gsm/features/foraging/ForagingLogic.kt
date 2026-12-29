package dev.gsm.features.foraging

import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal enum class ForagingIsland { GALATEA, TORRHUS_CANYON }

internal data class BlockCoord(val x: Int, val y: Int, val z: Int) {
    fun offset(dx: Int, dy: Int, dz: Int) = BlockCoord(x + dx, y + dy, z + dz)
}

internal object ForagingLogic {
    private val treeContribution = Regex("""You helped cut \d+(?:\.\d+)?% of the (\w+) Tree\.(?: \(x\d+\))?""")
    private val sweepStat = Regex("""Sweep:\s*[∮]*\s*(\d+(?:\.\d+)?)""")
    private val axeSweepStat = Regex("""Sweep:\s*[∮]*\s*\+?(\d+(?:\.\d+)?)""")
    private val treeProgressPercent = Regex("""(\d+(?:\.\d+)?)%""")
    private val treeNames = listOf("FIG", "MANGROVE", "HELIX")

    val skyBlockIslands = setOf(SkyBlockIsland.GALATEA, SkyBlockIsland.TORRHUS_CANYON)

    fun island(island: SkyBlockIsland): ForagingIsland? = when (island) {
        SkyBlockIsland.GALATEA -> ForagingIsland.GALATEA
        SkyBlockIsland.TORRHUS_CANYON -> ForagingIsland.TORRHUS_CANYON
        else -> null
    }

    fun felledTree(line: String): String? = treeContribution.matchEntire(line.trim())?.groupValues?.get(1)

    fun sweepStat(tabLines: List<String>): Double? =
        tabLines.firstNotNullOfOrNull { sweepStat.find(it)?.groupValues?.get(1)?.toDoubleOrNull() }

    fun axeSweepStat(lore: List<String>): Double? =
        lore.firstNotNullOfOrNull { axeSweepStat.find(stripFormatting(it))?.groupValues?.get(1)?.toDoubleOrNull() }

    data class TreeStand(val x: Double, val y: Double, val z: Double, val name: String)

    data class TreeProgress(val tree: String, val progress: String)

    fun treeProgress(stands: List<TreeStand>, playerName: String, px: Double, py: Double, pz: Double): TreeProgress? {
        val closest = stands
            .filter { stand -> treeNames.any { "$it TREE" in stand.name } }
            .minByOrNull { (it.x - px) * (it.x - px) + (it.y - py) * (it.y - py) + (it.z - pz) * (it.z - pz) }
            ?: return null
        val owned = stands.any { stand ->
            kotlin.math.abs(stand.x - closest.x) < 0.1 && kotlin.math.abs(stand.z - closest.z) < 0.1 &&
                kotlin.math.abs(stand.y - closest.y) < 2.0 && (playerName in stand.name || " players" in stand.name)
        }
        if (!owned) return null
        val tree = treeNames.first { "$it TREE" in closest.name }.lowercase().replaceFirstChar(Char::uppercase)
        val progress = treeProgressPercent.find(closest.name)?.value ?: return null
        return TreeProgress("$tree Tree", progress)
    }

    enum class SweepTree(val requiredSweep: List<Int>?) {
        FIG(listOf(7, 9, 11, 16, 21, 26, 34, 42, 50, 62, 74, 86, 102, 118, 134, 154, 174, 194, 214, 234)),
        MANGROVE(listOf(50, 55, 60, 75, 90, 105, 130, 155, 180, 230, 280, 330, 405, 480, 555, 655, 755, 855, 955, 1055)),
        HELIX(listOf(150, 160, 170, 200, 230, 260, 320, 380, 440, 540, 640, 740, 890, 1040, 1190, 1390, 1590, 1790, 1990, 2190)),
        BASIC(null),
    }

    private const val MAX_BASIC_LOGS = 36

    val sweepAxes = setOf(
        "JUNGLE_AXE", "TREECAPITATOR_AXE", "FIG_AXE", "FIGSTONE_AXE", "HELIX_CHOPPER",
        "ROOKIE_AXE", "PROMISING_AXE", "SWEET_AXE", "EFFICIENT_AXE",
    )

    fun isAxe(id: String?): Boolean = id != null && (id in sweepAxes || id.endsWith("_AXE") || id.endsWith("_CHOPPER"))

    fun axeId(id: String?): String? = id?.takeIf(::isAxe)

    private val treeBreakSound = "minecraft:entity.creaking.death"
    private val fusionMachineSounds = setOf("minecraft:entity.firework_rocket.blast", "minecraft:entity.firework_rocket.blast_far")

    fun isTreeBreakSound(id: String): Boolean = id == treeBreakSound

    fun isFusionMachineSound(id: String): Boolean = id in fusionMachineSounds

    fun maxSweptLogs(sweep: Double, tree: SweepTree): Int {
        val required = tree.requiredSweep ?: return minOf(1 + sweep.toInt(), MAX_BASIC_LOGS)
        val firstMissing = required.indexOfFirst { sweep < it }
        return if (firstMissing < 0) required.size else firstMissing
    }

    fun connectedLogs(
        start: BlockCoord, limit: Int, isLog: (BlockCoord) -> Boolean, sameTree: (BlockCoord, BlockCoord) -> Boolean,
    ): List<BlockCoord> {
        if (limit <= 0 || !isLog(start)) return emptyList()
        val found = mutableListOf<BlockCoord>()
        val seen = hashSetOf(start)
        val queue = ArrayDeque(listOf(start))
        while (found.size < limit) {
            val current = queue.removeFirstOrNull() ?: break
            found += current
            for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) {
                if (dx == 0 && dy == 0 && dz == 0) continue
                val next = current.offset(dx, dy, dz)
                if (next in seen || !isLog(next) || !sameTree(current, next)) continue
                seen += next
                queue += next
            }
        }
        return found
    }

    enum class Facing {
        NORTH, EAST, SOUTH, WEST
    }

    private val wallToFloor = mapOf(
        Facing.NORTH to Facing.WEST,
        Facing.EAST to Facing.SOUTH,
        Facing.SOUTH to Facing.EAST,
        Facing.WEST to Facing.NORTH,
    )

    data class TerracottaTile(val wall: BlockCoord, val floor: BlockCoord)

    val forestTempleTiles: List<TerracottaTile> = (0 until 8).flatMap { column ->
        listOf(
            TerracottaTile(BlockCoord(-633 - column, 66, 85), BlockCoord(-633 - column, 59, 76)),
            TerracottaTile(BlockCoord(-633 - column, 65, 85), BlockCoord(-633 - column, 59, 75)),
        )
    }

    fun terracottaRotations(wall: Facing, floor: Facing): Int {
        val target = wallToFloor.getValue(wall)
        val clockwiseTurns = (target.ordinal - floor.ordinal).mod(Facing.entries.size)
        return if (clockwiseTurns <= 2) clockwiseTurns else clockwiseTurns - Facing.entries.size
    }

    val desertGlassFloorCentre = BlockCoord(-612, 42, 227)
    val desertGlassWheelCentre = BlockCoord(-612, 47, 233)
    private const val MAX_GLASS_FLOOD = 1024

    fun <C : Any> desertButtonOrder(start: BlockCoord, glassColor: (BlockCoord) -> C?): List<C> {
        val counts = linkedMapOf<C, Int>()
        val seen = hashSetOf(start)
        val queue = ArrayDeque(listOf(start))
        while (seen.size <= MAX_GLASS_FLOOD) {
            val current = queue.removeFirstOrNull() ?: break
            glassColor(current)?.let { counts[it] = (counts[it] ?: 0) + 1 }
            for ((dx, dz) in horizontalNeighbours) {
                val next = current.offset(dx, 0, dz)
                if (seen.add(next) && glassColor(next) != null) queue += next
            }
        }
        return counts.entries.sortedBy { it.value }.map { it.key }
    }

    private val horizontalNeighbours = listOf(0 to -1, 1 to 0, 0 to 1, -1 to 0)

    val desertButtons: Map<String, BlockCoord> = mapOf(
        "brown" to BlockCoord(-611, 49, 232),
        "red" to BlockCoord(-612, 49, 232),
        "orange" to BlockCoord(-613, 49, 232),
        "yellow" to BlockCoord(-614, 48, 232),
        "lime" to BlockCoord(-614, 47, 232),
        "green" to BlockCoord(-614, 46, 232),
        "cyan" to BlockCoord(-613, 45, 232),
        "light_blue" to BlockCoord(-612, 45, 232),
        "blue" to BlockCoord(-611, 45, 232),
        "purple" to BlockCoord(-610, 46, 232),
        "magenta" to BlockCoord(-610, 47, 232),
        "pink" to BlockCoord(-610, 48, 232),
    )

    val desertStatueMoves: List<Pair<BlockCoord, BlockCoord>> = listOf(
        BlockCoord(-618, 46, 248) to BlockCoord(-616, 46, 248),
        BlockCoord(-607, 46, 249) to BlockCoord(-607, 46, 247),
        BlockCoord(-606, 46, 240) to BlockCoord(-608, 46, 240),
        BlockCoord(-617, 46, 241) to BlockCoord(-617, 46, 239),
    )

    val desertTempleAreas = setOf("Torrhus Springs", "Desert Temple")
}

internal class SweepDetailsTracker {
    data class Details(
        val maxSweep: Double,
        val effectiveSweep: Double,
        val tree: String?,
        val toughness: String?,
        val logs: String?,
        val throwPenalty: Int?,
        val stylePenalty: Int?,
        val correctStyle: String?,
    )

    var details: Details? = null
        private set
    private var receivedAt = 0L

    fun isSweepLine(line: String, now: Long): Boolean =
        header.matches(line) || (isCollecting(now) && followUps.any { it.matches(line) })

    fun observe(line: String, now: Long) {
        header.matchEntire(line)?.let { match ->
            val sweep = SkyBlockNumbers.parseGroupedDouble(match.groupValues[1]) ?: return
            details = Details(sweep, sweep, null, null, null, null, null, null)
            receivedAt = now
            return
        }
        if (!isCollecting(now)) return
        val current = details ?: return
        toughness.matchEntire(line)?.let { match ->
            val (tree, value, logs) = match.destructured
            details = current.copy(tree = tree, toughness = value, logs = logs)
            return
        }
        axeThrow.matchEntire(line)?.let { match ->
            val penalty = match.groupValues[1].toIntOrNull()?.takeIf { it in -100..0 } ?: return
            details = current.copy(effectiveSweep = current.effectiveSweep.penalised(penalty), throwPenalty = penalty, logs = match.groupValues[2])
            return
        }
        wrongStyle.matchEntire(line)?.let { match ->
            val penalty = match.groupValues[1].toIntOrNull()?.takeIf { it in -100..0 } ?: return
            details = current.copy(
                effectiveSweep = current.effectiveSweep.penalised(penalty), stylePenalty = penalty,
                logs = match.groupValues[2], correctStyle = match.groupValues[3].trim(),
            )
        }
    }

    fun visible(now: Long): Details? = details?.takeIf { now - receivedAt <= DISPLAY_MS }

    fun clear() {
        details = null
        receivedAt = 0L
    }

    private fun isCollecting(now: Long) = details != null && now - receivedAt <= FOLLOW_UP_MS

    private fun Double.penalised(percent: Int) = this * (1 + percent / 100.0)

    private companion object {
        const val FOLLOW_UP_MS = 5_000L
        const val DISPLAY_MS = 30_000L
        val header = Regex("""^\s*Sweep Details: ([\d,.]+)[∮] Sweep\s*$""")
        val toughness = Regex("""^\s*(.+?) Tree Toughness: ([\d.]+) ([\d.]+) Logs\s*$""")
        val axeThrow = Regex("""^\s*Axe throw: (-\d+)% Sweep ([\d.]+) Logs\s*$""")
        val wrongStyle = Regex("""^\s*Wrong Style: (-\d+)% Sweep ([\d.]+) Logs ([a-zA-Z ]*)!!\s*$""")
        val followUps = listOf(toughness, axeThrow, wrongStyle)
    }
}

internal class TunerTracker {
    enum class Pitch(val label: String, val soundPitch: Float) {
        LOW("Low", 0.0952381f), NORMAL("Normal", 0.7936508f), HIGH("High", 1.4920635f);

        companion object {
            fun fromSound(pitch: Float): Pitch? = entries.firstOrNull { kotlin.math.abs(it.soundPitch - pitch) < 0.0001f }
            fun fromLore(line: String): Pitch? = entries.firstOrNull { it.label in line }
        }
    }

    var targetSpeed: Int? = null
        private set
    var targetPitch: Pitch? = null
        private set
    private var lastTargetSlot: Int? = null
    private var ticksSinceMove = 0
    private var matchingPitchSamples = 0

    fun observeTargetSlot(slot: Int?) {
        val previous = lastTargetSlot
        if (slot != previous && previous != null) {
            speedForTicks(ticksSinceMove)?.let { targetSpeed = it }
            ticksSinceMove = 0
        } else if (slot != null) {
            ticksSinceMove++
        }
        lastTargetSlot = slot
    }

    fun observePitch(heard: Pitch, current: Pitch) {
        if (targetPitch != null) return
        if (heard != current) {
            targetPitch = heard
            return
        }
        if (++matchingPitchSamples >= PITCH_SAMPLES) targetPitch = current
    }

    fun reset() {
        targetSpeed = null
        targetPitch = null
        lastTargetSlot = null
        ticksSinceMove = 0
        matchingPitchSamples = 0
    }

    companion object {
        const val COLOR_SLOT = 46
        const val SPEED_SLOT = 48
        const val PITCH_SLOT = 50
        val targetSlots = 10..16
        const val SPEEDS = 5
        private const val PITCH_SAMPLES = 5
        private val speedTicks = listOf(50..64, 40..49, 30..39, 20..29, 10..19)
        private val speedLore = Regex(""":\s*([1-5])\s*$""")

        fun speedForTicks(ticks: Int): Int? = speedTicks.indexOfFirst { ticks in it }.takeIf { it >= 0 }?.plus(1)

        fun currentSpeed(lore: List<String>): Int? = lore.getOrNull(3)?.let { speedLore.find(it) }?.groupValues?.get(1)?.toInt()

        fun currentPitch(lore: List<String>): Pitch? = lore.getOrNull(2)?.let(Pitch::fromLore)

        fun cycleClicks(from: Int, to: Int, size: Int): Int {
            val forward = (to - from).mod(size)
            val backward = (from - to).mod(size)
            return if (forward <= backward) forward else -backward
        }
    }
}
