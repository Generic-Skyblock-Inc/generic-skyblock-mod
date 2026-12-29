package dev.gsm.features.dungeons

import dev.gsm.features.dungeons.tracker.RunChat
import dev.gsm.util.formatSecondsHundredths

internal data class FinishedRunSplits(
    val floor: DungeonFloor,
    val splits: Map<DungeonSplit, Long>,
    val totalMs: Long,
)

internal class RunSplitsTracker {
    var floor: DungeonFloor? = null
        private set
    var startedAtMs: Long? = null
        private set
    var finishedAtMs: Long? = null
        private set
    private var resultFinal = false
    private val times = linkedMapOf<DungeonSplit, Long>()
    val recorded: Map<DungeonSplit, Long> get() = times

    fun elapsedMs(nowMs: Long): Long? = startedAtMs?.let { ((finishedAtMs ?: nowMs) - it).coerceAtLeast(0L) }

    fun observe(currentFloor: DungeonFloor, line: String, nowMs: Long): FinishedRunSplits? {
        val message = DungeonBossParser.parse(line)
        if (message == DungeonBossMessage.RunStarting) {
            clear()
            floor = currentFloor
            startedAtMs = nowMs + RunSplitsLogic.LAST_COUNTDOWN_MS
            return null
        }
        val start = startedAtMs ?: return null
        if (resultFinal) return null
        if (DungeonBossParser.isDefeat(line)) {
            finishedAtMs = finishedAtMs ?: nowMs
            resultFinal = true
            return null
        }
        if (message == DungeonBossMessage.RunCompleted || finishedAtMs != null) {
            val end = finishedAtMs ?: nowMs
            finishedAtMs = end
            val result = RunChat.parse(line)
            if (result !is RunChat.Line.BossDefeated) {
                resultFinal = result == RunChat.Line.ExtraStats
                return null
            }
            resultFinal = true
            return FinishedRunSplits(floor ?: currentFloor, times.toMap(), (end - start).coerceAtLeast(0L))
        }
        val split = DungeonSplits.matchSplit(floor ?: currentFloor, line) ?: return null
        times.putIfAbsent(split, (nowMs - start).coerceAtLeast(0L))
        return null
    }

    fun clear() {
        floor = null
        startedAtMs = null
        finishedAtMs = null
        resultFinal = false
        times.clear()
    }
}

internal object RunSplitsLogic {
    const val LAST_COUNTDOWN_MS = 1_000L

    fun formatMillis(millis: Long): String {
        val clamped = millis.coerceAtLeast(0L)
        val totalSeconds = clamped / 1_000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        val hundredths = (clamped % 1_000L) / 10L
        return if (minutes > 0L) {
            "$minutes:${seconds.toString().padStart(2, '0')}.${hundredths.toString().padStart(2, '0')}"
        } else {
            formatSecondsHundredths(clamped)
        }
    }

    fun formatDelta(deltaMs: Long): String {
        val sign = if (deltaMs <= 0L) "-" else "+"
        val absMs = kotlin.math.abs(deltaMs)
        return "$sign${formatSecondsHundredths(absMs)}"
    }
}
