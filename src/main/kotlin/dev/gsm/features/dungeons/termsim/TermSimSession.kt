package dev.gsm.features.dungeons.termsim

import dev.gsm.features.dungeons.MelodyBeat
import dev.gsm.features.dungeons.MelodyMetronome
import dev.gsm.features.dungeons.TerminalHints
import dev.gsm.features.dungeons.TerminalSlot
import dev.gsm.features.dungeons.TerminalType
import dev.gsm.util.OverlayButton
import kotlin.random.Random

internal sealed interface TermSimMode {
    data class Single(val type: TerminalType) : TermSimMode
    data object Shuffle : TermSimMode

    companion object {
        private val names = linkedMapOf(
            "panes" to TerminalType.PANES,
            "numbers" to TerminalType.NUMBERS,
            "order" to TerminalType.NUMBERS,
            "rubix" to TerminalType.RUBIX,
            "colours" to TerminalType.SELECT,
            "select-all" to TerminalType.SELECT,
            "starts-with" to TerminalType.STARTS_WITH,
            "melody" to TerminalType.MELODY,
        )
        private const val RANDOM = "random"

        val commandNames: List<String> = names.keys.toList() + RANDOM

        fun parse(name: String): TermSimMode? {
            val key = name.lowercase()
            if (key == RANDOM) return Shuffle
            return names[key]?.let(::Single)
        }
    }
}

internal class TermSimRecords(initial: Map<TerminalType, Long> = emptyMap()) {
    private val best = initial.filterValues { it > 0 }.toMutableMap()

    fun best(type: TerminalType): Long? = best[type]

    fun record(type: TerminalType, millis: Long): Boolean {
        if (millis <= 0) return false
        val previous = best[type]
        if (previous != null && previous <= millis) return false
        best[type] = millis
        return true
    }

    fun clear() = best.clear()

    fun snapshot(): Map<TerminalType, Long> = best.toMap()
}

internal class TermSimSolver(val board: TermSimBoard, val solver: TerminalHints) {
    private val metronome = MelodyMetronome()
    private var revision = 0

    val slots: List<TerminalSlot?> get() = List(board.type.chestSize, board::slot)

    fun hints(nowMs: Long): List<TerminalHints.Hint> = solver.hintsForBoard(board.slots, revision, nowMs)

    fun melodyBeat(nowMs: Long): MelodyBeat? {
        hints(nowMs)
        return metronome.beat(solver.melody)
    }

    fun beforeClick(index: Int, button: OverlayButton, nowMs: Long) {
        hints(nowMs)
        solver.click(index, revision, nowMs, if (button == OverlayButton.RIGHT) -1 else 1)
        revision++
    }
}

internal data class TermSimRun(val type: TerminalType, val millis: Long, val misclicks: Int, val newBest: Boolean)

internal class TermSimSession(
    private val mode: TermSimMode,
    private val records: TermSimRecords,
    private val random: Random,
    private val clock: () -> Long,
    private val newBoard: (TerminalType, Random) -> TermSimBoard,
    private val onRecord: () -> Unit,
) {
    var board: TermSimBoard = newBoard(nextType(), random)
        private set
    var misclicks = 0
        private set
    var lastRun: TermSimRun? = null
        private set
    private var startedAt = clock()

    val elapsedMs: Long get() = (clock() - startedAt).coerceAtLeast(0)

    fun tick() = board.tick()

    fun click(index: Int, button: OverlayButton): TermSimClick {
        val result = board.click(index, button)
        if (result == TermSimClick.WRONG) misclicks++
        if (result == TermSimClick.IGNORED || !board.solved) return result
        val millis = elapsedMs
        val newBest = records.record(board.type, millis)
        lastRun = TermSimRun(board.type, millis, misclicks, newBest)
        if (newBest) onRecord()
        board = newBoard(nextType(), random)
        misclicks = 0
        startedAt = clock()
        return TermSimClick.SOLVED
    }

    private fun nextType(): TerminalType = when (mode) {
        is TermSimMode.Single -> mode.type
        TermSimMode.Shuffle -> TerminalType.entries.random(random)
    }
}
