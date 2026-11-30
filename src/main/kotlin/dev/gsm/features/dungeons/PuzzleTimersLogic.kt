package dev.gsm.features.dungeons

import dev.gsm.util.JsonFiles
import dev.gsm.util.stripFormatting
import java.io.IOException
import java.nio.file.Path

internal enum class PuzzleState { PENDING, SOLVED, FAILED }

internal data class PuzzleRow(val name: String, val state: PuzzleState)

internal object PuzzleTab {
    private const val UNKNOWN = "???"
    private val row = Regex("""([A-Za-z]+(?: [A-Za-z]+)*|\?\?\?): \[([✔✓✖✘X✦])] ?(?:\((\w{1,16})\))?""")
    private val count = Regex("""Puzzles: \((\d+)\)""")

    fun expectedCount(lines: List<String>): Int? = lines.firstNotNullOfOrNull { line ->
        count.matchEntire(stripFormatting(line).trim())?.groupValues?.get(1)?.toIntOrNull()
    }

    fun parse(lines: List<String>): List<PuzzleRow> = lines.mapNotNull { line ->
        val match = row.matchEntire(stripFormatting(line).trim()) ?: return@mapNotNull null
        val (name, mark) = match.destructured
        if (name == UNKNOWN) return@mapNotNull null
        val state = when (mark) {
            "✦" -> PuzzleState.PENDING
            "✔", "✓" -> PuzzleState.SOLVED
            else -> PuzzleState.FAILED
        }
        PuzzleRow(name, state)
    }

    fun players(lines: List<String>): Map<String, String> = lines.mapNotNull { line ->
        val match = row.matchEntire(stripFormatting(line).trim()) ?: return@mapNotNull null
        val (name, _, player) = match.destructured
        if (name == UNKNOWN || player.isEmpty()) null else name to player
    }.toMap()
}

internal data class PuzzleSolve(val name: String, val millis: Long)

internal class PuzzleTimer {
    private val startedAt = mutableMapOf<String, Long>()
    private val settled = mutableSetOf<String>()

    fun observe(rows: List<PuzzleRow>, now: Long): List<PuzzleSolve> = rows.mapNotNull { row ->
        if (row.name in settled) return@mapNotNull null
        when (row.state) {
            PuzzleState.PENDING -> {
                startedAt.putIfAbsent(row.name, now)
                null
            }
            PuzzleState.SOLVED -> {
                settled += row.name
                startedAt[row.name]?.let { PuzzleSolve(row.name, (now - it).coerceAtLeast(0)) }
            }
            PuzzleState.FAILED -> {
                settled += row.name
                null
            }
        }
    }

    fun startedAt(name: String): Long? = if (name in settled) null else startedAt[name]

    fun clear() {
        startedAt.clear()
        settled.clear()
    }
}

internal data class PuzzleHudRow(val name: String, val state: PuzzleState, val elapsedMs: Long?)

internal object PuzzleHudRows {
    const val UNDISCOVERED = "???"

    fun build(rows: List<PuzzleRow>, expected: Int?, startedAt: (String) -> Long?, now: Long): List<PuzzleHudRow> {
        val known = rows.map { row ->
            val elapsed = if (row.state == PuzzleState.PENDING) startedAt(row.name)?.let { (now - it).coerceAtLeast(0) } else null
            PuzzleHudRow(row.name, row.state, elapsed)
        }
        val missing = ((expected ?: 0) - known.size).coerceAtLeast(0)
        return known + List(missing) { PuzzleHudRow(UNDISCOVERED, PuzzleState.PENDING, null) }
    }
}

internal object PuzzleFailChat {
    const val DRAFT_COMMAND = "/gfs architect's first draft 1"
    private val fail = Regex(
        """PUZZLE FAIL! (\w{1,16}) .+|\[STATUE] Oruo the Omniscient: (\w{1,16}) chose the wrong answer! I shall never forget this moment of misrememberance\.""",
    )

    private val draftUsed = Regex("""You used the Architect's First Draft to reset (.+)!""")

    fun failedPlayer(raw: String): String? {
        val match = fail.matchEntire(stripFormatting(raw).trim()) ?: return null
        return match.groupValues[1].ifEmpty { match.groupValues[2] }
    }

    fun draftResetPuzzle(raw: String): String? = draftUsed.matchEntire(stripFormatting(raw).trim())?.groupValues?.get(1)
}

internal data class PuzzleBestResult(val solve: PuzzleSolve, val previousBest: Long?) {
    val newBest: Boolean get() = previousBest == null || solve.millis < previousBest
}

internal class PuzzleBestsStore(private val path: Path) {
    private val bests = mutableMapOf<String, Long>()
    var readable = false
        private set

    operator fun get(name: String): Long? = bests[name]

    fun load(): Exception? {
        if (readable) return null
        val stored = try {
            JsonFiles.readRecoverable(path) { content, _ ->
                JsonFiles.prettyJson.decodeFromString<Map<String, Long>>(content).filterValues { it > 0 }
            }.orEmpty()
        } catch (unreadable: IOException) {
            return unreadable
        } catch (corrupt: IllegalArgumentException) {
            readable = true
            return corrupt
        }
        for ((name, millis) in stored) record(PuzzleSolve(name, millis))
        readable = true
        return null
    }

    fun record(solve: PuzzleSolve): PuzzleBestResult {
        val result = PuzzleBestResult(solve, bests[solve.name])
        if (result.newBest) bests[solve.name] = solve.millis
        return result
    }

    fun clear() = bests.clear()

    fun save(): Boolean {
        if (!readable) return false
        val content = JsonFiles.prettyJson.encodeToString<Map<String, Long>>(bests.toSortedMap())
        JsonFiles.writeAtomic(path, "gsm-puzzle-pbs-", content)
        return true
    }
}
