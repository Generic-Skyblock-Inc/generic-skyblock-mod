package dev.gsm.features.dungeons.run

import dev.gsm.features.dungeons.DungeonBossTracker
import dev.gsm.features.dungeons.DungeonFloor
import dev.gsm.features.dungeons.RunSplitsLogic
import dev.gsm.util.formatDuration
import java.util.EnumMap
import java.util.EnumSet

internal enum class RunSummaryPart(val label: String) {
    SCORE("Score and Stats"),
    RUN_TIME("Run Time"),
    PHASE_TIMES("Phase Times"),
    ROOM_SPLITS("Room Splits"),
    PLAYER_SECRETS("Secrets per Player"),
}

internal data class SummaryLine(val text: String, val names: List<String> = emptyList())

internal object RunSummaryLines {
    fun runTime(floor: DungeonFloor, totalMs: Long, previousBestMs: Long?): String {
        val best = when {
            previousBestMs == null -> "first pb"
            totalMs < previousBestMs -> "new pb, was ${RunSplitsLogic.formatMillis(previousBestMs)}"
            else -> "pb ${RunSplitsLogic.formatMillis(previousBestMs)}"
        }
        return "${floor.name} run: ${RunSplitsLogic.formatMillis(totalMs)}, $best"
    }

    fun phaseTimes(splits: List<DungeonBossTracker.PhaseSplit>): String? {
        if (splits.isEmpty()) return null
        return "phase times: " + splits.joinToString(", ") { "${it.phase.label.lowercase()} ${formatDuration(it.durationMs)}" }
    }

    fun roomSplits(splits: List<RoomSplitLog.Split>): List<String> {
        if (splits.isEmpty()) return emptyList()
        return listOf("room splits") + splits.map(RoomSplitLog::format)
    }
}

internal class RunSummaryBlock(private val maxWaitMs: Long) {
    private val held = EnumMap<RunSummaryPart, MutableList<SummaryLine>>(RunSummaryPart::class.java)
    private val awaited = EnumSet.noneOf(RunSummaryPart::class.java)
    private var deadlineMs: Long? = null

    fun open(nowMs: Long, awaitedParts: Set<RunSummaryPart>) {
        if (deadlineMs != null) return
        deadlineMs = nowMs + maxWaitMs
        awaited += awaitedParts
    }

    fun offer(part: RunSummaryPart, lines: List<SummaryLine>): List<SummaryLine> {
        if (deadlineMs == null) return lines
        awaited -= part
        held.getOrPut(part, ::mutableListOf) += lines
        return emptyList()
    }

    fun takeWhenReady(nowMs: Long): List<SummaryLine> {
        val deadline = deadlineMs ?: return emptyList()
        return if (awaited.isEmpty() || nowMs >= deadline) take() else emptyList()
    }

    fun take(): List<SummaryLine> {
        val lines = held.values.flatten()
        clear()
        return lines
    }

    fun clear() {
        held.clear()
        awaited.clear()
        deadlineMs = null
    }
}
