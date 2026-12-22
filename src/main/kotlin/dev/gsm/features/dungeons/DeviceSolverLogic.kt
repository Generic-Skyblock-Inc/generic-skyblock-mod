package dev.gsm.features.dungeons

import net.minecraft.core.BlockPos
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

internal object DeviceSolverLogic {
    private const val GOLDOR_MIN_Y = 100.0
    private const val GOLDOR_MAX_Y = 155.0

    fun inGoldorPhase(floor: DungeonFloor, bossEntered: Boolean, playerY: Double): Boolean =
        (floor == DungeonFloor.F7 || floor == DungeonFloor.M7) && bossEntered && playerY > GOLDOR_MIN_Y && playerY <= GOLDOR_MAX_Y
}

internal enum class SimonFace { LANTERN, OBSIDIAN, OTHER }

internal enum class SimonButton { MISSING, RELEASED, PRESSED }

internal class SimonSaysSolver(private val tracker: SimonRunTracker = SimonRunTracker()) {
    private class UnconfirmedClick(val index: Int, var ticksLeft: Int)

    private val order = mutableListOf<BlockPos>()
    private var nextIndex = 0
    private val unconfirmed = ArrayDeque<UnconfirmedClick>()
    private var firstRound = true
    private var ticksSinceLantern = -1
    private var startPressed = false
    private var faces = emptyMap<BlockPos, SimonFace>()
    private var buttons = emptyMap<BlockPos, SimonButton>()

    val remaining: List<BlockPos>
        get() = if (nextIndex < order.size) order.subList(nextIndex, order.size).toList() else emptyList()

    fun observe(startButtonPressed: Boolean, currentFaces: Map<BlockPos, SimonFace>, currentButtons: Map<BlockPos, SimonButton>) {
        if (startButtonPressed && !startPressed) onStartPressed()
        startPressed = startButtonPressed
        for ((slot, face) in currentFaces) {
            if (faces[slot] == SimonFace.LANTERN && face == SimonFace.OBSIDIAN) observeFlash(slot)
        }
        for ((slot, button) in currentButtons) {
            val previous = buttons[slot] ?: continue
            when {
                button == SimonButton.MISSING && previous != SimonButton.MISSING ->
                    if (currentButtons.values.count { it == SimonButton.MISSING } > GRID_THRESHOLD) resetSolution()
                button == SimonButton.PRESSED && previous == SimonButton.RELEASED -> observePress(slot)
            }
        }
        tracker.gridShown(gridShown(currentButtons))
        for ((slot, face) in currentFaces) if (face == SimonFace.LANTERN) tracker.lanternLit(slot)
        faces = currentFaces
        buttons = currentButtons
        expireUnconfirmedClicks()
        if (firstRound && ticksSinceLantern++ > FLASH_SETTLE_TICKS && gridShown(currentButtons)) firstRound = false
    }

    fun click(slot: BlockPos): Int? {
        val next = order.getOrNull(nextIndex)
        if (slot != next) return null
        unconfirmed.addLast(UnconfirmedClick(nextIndex, CONFIRM_TICKS))
        nextIndex++
        return order.size.takeIf { nextIndex == order.size }
    }

    fun onStartPressed() {
        resetSolution()
        firstRound = true
        startPressed = true
        tracker.startPressed()
    }

    fun onFaceUpdate(slot: BlockPos, oldFace: SimonFace, newFace: SimonFace) {
        if (oldFace == SimonFace.LANTERN && newFace == SimonFace.OBSIDIAN) observeFlash(slot)
        faces = faces + (slot to newFace)
    }

    fun onButtonUpdate(slot: BlockPos, oldButton: SimonButton, newButton: SimonButton) {
        val updated = buttons + (slot to newButton)
        buttons = updated
        when {
            newButton == SimonButton.MISSING && oldButton != SimonButton.MISSING ->
                if (updated.values.count { it == SimonButton.MISSING } > GRID_THRESHOLD) resetSolution()
            newButton == SimonButton.PRESSED && oldButton == SimonButton.RELEASED -> observePress(slot)
        }
        tracker.gridShown(gridShown(updated))
    }

    fun reset() {
        resetSolution()
        firstRound = false
    }

    fun clear() {
        resetSolution()
        firstRound = true
        startPressed = false
        faces = emptyMap()
        buttons = emptyMap()
    }

    private fun gridShown(buttons: Map<BlockPos, SimonButton>): Boolean =
        buttons.values.count { it != SimonButton.MISSING } > GRID_THRESHOLD

    private fun observeFlash(slot: BlockPos) {
        tracker.lanternLit(slot)
        if (slot in order) return
        order.add(slot)
        ticksSinceLantern = 0
        if (!firstRound) return
        when (order.size) {
            2 -> order.reverse()
            3 -> order.removeAt(order.lastIndex - 1)
        }
    }

    private fun expireUnconfirmedClicks() {
        for (click in unconfirmed) click.ticksLeft--
        val oldest = unconfirmed.firstOrNull() ?: return
        if (oldest.ticksLeft > 0) return
        nextIndex = oldest.index
        unconfirmed.clear()
    }

    private fun observePress(slot: BlockPos) {
        val index = order.indexOf(slot)
        tracker.pressed(index, order.lastIndex)
        if (index < 0) unconfirmed.clear() else unconfirmed.removeAll { it.index <= index }
        nextIndex = if (index < 0) 0 else maxOf(nextIndex, index + 1)
        if (index == order.lastIndex) {
            resetSolution()
            firstRound = false
        }
    }

    private fun resetSolution() {
        order.clear()
        nextIndex = 0
        unconfirmed.clear()
        ticksSinceLantern = -1
    }

    private companion object {
        const val GRID_THRESHOLD = 8
        const val FLASH_SETTLE_TICKS = 10
        const val CONFIRM_TICKS = 10
    }
}

internal object ArrowAlignLogic {
    const val FRAME_COUNT = 25
    const val MISSING = -1
    private const val ROTATIONS = 8
    private const val COLUMN_HEIGHT = 5
    private const val COLUMNS = 5
    val gridCorner = BlockPos(-2, 120, 75)
    val center = BlockPos(0, 120, 77)

    private val solutions = listOf(
        listOf(7, 7, -1, -1, -1, 1, -1, -1, -1, -1, 1, 3, 3, 3, 3, -1, -1, -1, -1, 1, -1, -1, -1, 7, 1),
        listOf(-1, -1, 7, 7, 5, -1, 7, 1, -1, 5, -1, -1, -1, -1, -1, -1, 7, 5, -1, 1, -1, -1, 7, 7, 1),
        listOf(7, 7, -1, -1, -1, 1, -1, -1, -1, -1, 1, 3, -1, 7, 5, -1, -1, -1, -1, 5, -1, -1, -1, 3, 3),
        listOf(5, 3, 3, 3, -1, 5, -1, -1, -1, -1, 7, 7, -1, -1, -1, 1, -1, -1, -1, -1, 1, 3, 3, 3, -1),
        listOf(5, 3, 3, 3, 3, 5, -1, -1, -1, 1, 7, 7, -1, -1, 1, -1, -1, -1, -1, 1, -1, 7, 7, 7, 1),
        listOf(7, 7, 7, 7, -1, 1, -1, -1, -1, -1, 1, 3, 3, 3, 3, -1, -1, -1, -1, 1, -1, 7, 7, 7, 1),
        listOf(-1, -1, -1, -1, -1, 1, -1, 1, -1, 1, 1, -1, 1, -1, 1, 1, -1, 1, -1, 1, -1, -1, -1, -1, -1),
        listOf(-1, -1, -1, -1, -1, 1, 3, 3, 3, 3, -1, -1, -1, -1, 1, 7, 7, 7, 7, 1, -1, -1, -1, -1, -1),
        listOf(-1, -1, -1, -1, -1, -1, 1, -1, 1, -1, 7, 1, 7, 1, 3, 1, -1, 1, -1, 1, -1, -1, -1, -1, -1),
    )

    fun framePosition(index: Int): BlockPos = gridCorner.offset(0, index % COLUMN_HEIGHT, index / COLUMN_HEIGHT)

    fun frameIndex(pos: BlockPos): Int? {
        val row = pos.y - gridCorner.y
        val column = pos.z - gridCorner.z
        if (pos.x != gridCorner.x || row !in 0 until COLUMN_HEIGHT || column !in 0 until COLUMNS) return null
        return row + column * COLUMN_HEIGHT
    }

    fun clicksNeeded(current: Int, target: Int): Int = Math.floorMod(target - current, ROTATIONS)

    fun rotate(rotation: Int): Int = (rotation + 1) % ROTATIONS

    fun solution(rotations: List<Int>): List<Int>? {
        require(rotations.size == FRAME_COUNT)
        return solutions.firstOrNull { candidate ->
            candidate.indices.all { (candidate[it] == MISSING) == (rotations[it] == MISSING) }
        }
    }

    fun remainingClicks(rotations: List<Int>): Map<Int, Int> {
        val solution = solution(rotations) ?: return emptyMap()
        return buildMap {
            for (index in solution.indices) {
                if (solution[index] == MISSING) continue
                val clicks = clicksNeeded(rotations[index], solution[index])
                if (clicks != 0) put(index, clicks)
            }
        }
    }
}

internal class ArrowAlignTracker {
    private var rotations = List(ArrowAlignLogic.FRAME_COUNT) { ArrowAlignLogic.MISSING }
    private val clickedAt = mutableMapOf<Int, Long>()

    var remaining = emptyMap<Int, Int>()
        private set

    fun observe(observed: List<Int>, tick: Long) {
        require(observed.size == ArrowAlignLogic.FRAME_COUNT)
        clickedAt.values.removeIf { tick - it >= PREDICTION_TICKS }
        rotations = observed.mapIndexed { index, rotation ->
            if (index in clickedAt && rotations[index] != ArrowAlignLogic.MISSING) rotations[index] else rotation
        }
        remaining = ArrowAlignLogic.remainingClicks(rotations)
    }

    fun click(index: Int, tick: Long) {
        val rotation = rotations[index]
        if (rotation == ArrowAlignLogic.MISSING) return
        rotations = rotations.toMutableList().also { it[index] = ArrowAlignLogic.rotate(rotation) }
        clickedAt[index] = tick
        remaining = ArrowAlignLogic.remainingClicks(rotations)
    }

    fun clear() {
        rotations = List(ArrowAlignLogic.FRAME_COUNT) { ArrowAlignLogic.MISSING }
        clickedAt.clear()
        remaining = emptyMap()
    }

    private companion object {
        const val PREDICTION_TICKS = 20L
    }
}

internal data class ArrowsAim(val position: Vec3, val covered: Set<BlockPos>)

internal object ArrowsDeviceLogic {
    val targets = listOf(
        BlockPos(68, 130, 50), BlockPos(66, 130, 50), BlockPos(64, 130, 50),
        BlockPos(68, 128, 50), BlockPos(66, 128, 50), BlockPos(64, 128, 50),
        BlockPos(68, 126, 50), BlockPos(66, 126, 50), BlockPos(64, 126, 50),
    )
    private const val PAIR_SPACING = 2
    private const val EXTRA_AIMS = 2
    private val deviceComplete = Regex("""^(.{1,16}) completed a device! \((\d)/(\d)\)$""")

    private val adjacentPairs = targets.flatMapIndexed { index, first ->
        targets.drop(index + 1).filter { second ->
            abs(first.x - second.x) == PAIR_SPACING && first.y == second.y && first.z == second.z
        }.map { first to it }
    }

    fun inRoom(x: Double, y: Double, z: Double): Boolean =
        x in 20.0..89.0 && y in 100.0..151.0 && z in 30.0..51.0

    fun completedBy(line: String): String? = deviceComplete.matchEntire(line)?.groupValues?.get(1)

    fun aimPositions(target: BlockPos, marked: Set<BlockPos>): List<ArrowsAim> {
        fun aim(pair: Pair<BlockPos, BlockPos>): ArrowsAim? {
            val covered = pair.toList().filterTo(mutableSetOf()) { it !in marked }
            if (covered.isEmpty()) return null
            val (first, second) = pair
            return ArrowsAim(Vec3((first.x + second.x) / 2.0 + 0.5, first.y + 0.5, first.z + 0.5), covered)
        }
        val (withTarget, others) = adjacentPairs.partition { target == it.first || target == it.second }
        val primary = withTarget.mapNotNull(::aim).maxByOrNull { it.covered.size } ?: return emptyList()
        val candidates = others.mapNotNull(::aim)
        val chosen = mutableListOf(primary)
        val covered = primary.covered.toMutableSet()
        repeat(EXTRA_AIMS) {
            val last = chosen.last().position
            val best = candidates.filterNot { it in chosen }.maxWithOrNull(
                compareBy<ArrowsAim>({ aim -> aim.covered.count { it !in covered } }, { it.covered.size }, { -it.position.distanceTo(last) }),
            ) ?: return chosen
            chosen.add(best)
            covered.addAll(best.covered)
        }
        return chosen
    }
}

internal enum class ArrowsBlock { EMERALD, BLUE_TERRACOTTA, OTHER }

internal class ArrowsDeviceTracker {
    private val hit = mutableSetOf<BlockPos>()
    private var blocks = emptyMap<BlockPos, ArrowsBlock>()

    val marked: Set<BlockPos> get() = hit
    var target: BlockPos? = null
        private set
    var aims = emptyList<ArrowsAim>()
        private set
    var completed = false
        private set

    fun observe(current: Map<BlockPos, ArrowsBlock>) {
        if (completed) return
        var changed = false
        for ((pos, block) in current) {
            val previous = blocks[pos]
            if (previous == ArrowsBlock.EMERALD && block == ArrowsBlock.BLUE_TERRACOTTA) {
                hit.add(pos)
                if (target == pos) target = null
                changed = true
            } else if (previous == ArrowsBlock.BLUE_TERRACOTTA && block == ArrowsBlock.EMERALD) {
                hit.remove(pos)
                target = pos
                changed = true
            }
        }
        blocks = current
        if (changed) aims = target?.let { ArrowsDeviceLogic.aimPositions(it, hit) }.orEmpty()
    }

    fun onBlockUpdate(pos: BlockPos, oldBlock: ArrowsBlock, newBlock: ArrowsBlock) {
        if (completed) return
        var changed = false
        if (oldBlock == ArrowsBlock.EMERALD && newBlock == ArrowsBlock.BLUE_TERRACOTTA) {
            hit.add(pos)
            if (target == pos) target = null
            changed = true
        } else if (oldBlock == ArrowsBlock.BLUE_TERRACOTTA && newBlock == ArrowsBlock.EMERALD) {
            hit.remove(pos)
            target = pos
            changed = true
        }
        blocks = blocks + (pos to newBlock)
        if (changed) aims = target?.let { ArrowsDeviceLogic.aimPositions(it, hit) }.orEmpty()
    }

    fun complete() {
        resetMarks()
        completed = true
    }

    fun clear() {
        resetMarks()
        completed = false
    }

    private fun resetMarks() {
        hit.clear()
        blocks = emptyMap()
        target = null
        aims = emptyList()
    }
}

internal object LightsOnLogic {
    val levers = listOf(
        BlockPos(62, 136, 142), BlockPos(58, 136, 142),
        BlockPos(60, 135, 142), BlockPos(60, 134, 142),
        BlockPos(62, 133, 142), BlockPos(58, 133, 142),
    )

    fun unlit(powered: Map<BlockPos, Boolean>): List<BlockPos> = levers.filter { powered[it] == false }
}

internal class PressurePlateRelease {
    private var power: Int? = null

    fun observe(next: Int?): Boolean {
        val released = (power ?: 0) > 0 && next == 0
        power = next
        return released
    }

    fun clear() {
        power = null
    }

    companion object {
        val targetPracticePlate = BlockPos(63, 127, 35)
    }
}
