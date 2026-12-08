package dev.gsm.features.dungeons.tracker

import dev.gsm.features.dungeons.DungeonFloor
import dev.gsm.util.cleanText

internal object RunChat {
    sealed interface Line {
        data class TeamScore(val score: Int, val grade: String) : Line
        data class BossDefeated(val seconds: Int) : Line
        data object ExtraStats : Line
        data class ChestRewards(val type: String) : Line
        data object KismetUsed : Line
    }

    private val teamScore = Regex("""Team Score: (\d+) \(([A-Z+]{1,2})\)(?:\s*\(NEW RECORD!\))?""")
    private val bossDefeated = Regex("""☠ Defeated .+ in (?:(\d+)h\s*)?(?:(\d+)m\s*)?(\d+)s(?:\s*\(NEW RECORD!\))?""")
    private val chestRewards = Regex("""(WOOD|GOLD|DIAMOND|EMERALD|OBSIDIAN|BEDROCK) CHEST REWARDS""")

    fun parse(raw: String): Line? {
        val line = cleanText(raw)
        teamScore.matchEntire(line)?.let { return Line.TeamScore(it.groupValues[1].toInt(), it.groupValues[2]) }
        bossDefeated.matchEntire(line)?.let { match ->
            val (hours, minutes, seconds) = match.destructured
            return Line.BossDefeated((hours.toIntOrNull() ?: 0) * 3600 + (minutes.toIntOrNull() ?: 0) * 60 + seconds.toInt())
        }
        chestRewards.matchEntire(line)?.let { return Line.ChestRewards(it.groupValues[1]) }
        return when (line) {
            "> EXTRA STATS <" -> Line.ExtraStats
            "You used a Kismet Feather!" -> Line.KismetUsed
            else -> null
        }
    }
}

internal class RunRecorder {
    private class Pending(
        val dungeonRun: Int, val floor: DungeonFloor, val endedAt: Long, val wallMs: Long, val score: Int, val grade: String,
    ) {
        var bossSeconds: Int? = null
    }

    private var pending: Pending? = null
    private var lastRecorded: Int? = null

    fun scored(dungeonRun: Int, floor: DungeonFloor, endedAt: Long, wallMs: Long, score: Int, grade: String) {
        if (lastRecorded == dungeonRun || pending?.dungeonRun == dungeonRun) return
        pending = Pending(dungeonRun, floor, endedAt, wallMs, score, grade)
    }

    fun bossDefeated(seconds: Int) {
        pending?.bossSeconds = seconds
    }

    fun finish(selection: (DungeonFloor) -> MeterSelection?): TrackedRun? {
        val run = pending ?: return null
        pending = null
        lastRecorded = run.dungeonRun
        val official = run.bossSeconds
        val durationMs = official?.times(1000L) ?: run.wallMs
        val meter = if (official == null) null else RunTrackerLogic.meterShare(selection(run.floor), run.score, run.grade)
        return TrackedRun(run.floor, run.endedAt - durationMs, run.endedAt, run.score, run.grade, completed = official != null, meter = meter)
    }
}
