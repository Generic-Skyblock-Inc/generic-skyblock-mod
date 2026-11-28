package dev.gsm.features.dungeons

import dev.gsm.util.JsonFiles
import dev.gsm.util.stripFormatting
import java.io.IOException
import java.nio.file.Path

internal enum class TerminalType(val label: String) {
    PANES("Correct Panes"),
    RUBIX("Change Colors"),
    NUMBERS("Click in Order"),
    STARTS_WITH("Starts With"),
    SELECT("Select All"),
    MELODY("Melody");

    companion object {
        private val startsWith = Regex("""What starts with: '[A-Za-z]'\?""")
        private val select = Regex("""Select all the [A-Za-z ]+ items!""")

        fun fromTitle(title: String): TerminalType? = when {
            title == "Correct all the panes!" -> PANES
            title == "Change all to same color!" -> RUBIX
            title == "Click in order!" -> NUMBERS
            title == "Click the button on time!" -> MELODY
            startsWith.matches(title) -> STARTS_WITH
            select.matches(title) -> SELECT
            else -> null
        }
    }
}

internal object TerminalChat {
    private val terminalActivated = Regex("""(\w{1,16}) activated a terminal! \(\d/\d\)""")

    fun terminalSolver(raw: String): String? =
        terminalActivated.matchEntire(stripFormatting(raw).trim())?.groupValues?.get(1)
}

internal data class TerminalSolve(val type: TerminalType, val millis: Long)

internal class TerminalTimer {
    private data class OpenTerminal(val type: TerminalType, val openedAt: Long)

    private var lastOpened: OpenTerminal? = null

    fun opened(type: TerminalType, now: Long) {
        lastOpened = OpenTerminal(type, now)
    }

    fun solved(now: Long): TerminalSolve? {
        val terminal = lastOpened ?: return null
        lastOpened = null
        return TerminalSolve(terminal.type, (now - terminal.openedAt).coerceAtLeast(0))
    }

    fun clear() {
        lastOpened = null
    }
}

internal class OpenTerminalTracker {
    var current: TerminalType? = null
        private set

    fun observe(type: TerminalType?): Boolean {
        val started = type != null && type != current
        current = type
        return started
    }

    fun end() {
        current = null
    }
}

internal data class TerminalBestResult(val solve: TerminalSolve, val previousBest: Long?) {
    val newBest: Boolean get() = previousBest == null || solve.millis < previousBest
}

internal class TerminalBests(initial: Map<TerminalType, Long> = emptyMap()) {
    private val bests = initial.filterValues { it > 0 }.toMutableMap()

    operator fun get(type: TerminalType): Long? = bests[type]

    fun record(solve: TerminalSolve): TerminalBestResult {
        val result = TerminalBestResult(solve, bests[solve.type])
        if (result.newBest) bests[solve.type] = solve.millis
        return result
    }

    fun snapshot(): Map<TerminalType, Long> = bests.toMap()

    fun merge(stored: Map<TerminalType, Long>) {
        for ((type, millis) in stored) record(TerminalSolve(type, millis))
    }

    fun clear() = bests.clear()

    companion object {
        fun encode(bests: Map<TerminalType, Long>): Map<String, Long> =
            bests.entries.associate { (type, millis) -> type.name to millis }.toSortedMap()

        fun decode(stored: Map<String, Long>): Map<TerminalType, Long> = buildMap {
            for ((name, millis) in stored) {
                val type = TerminalType.entries.firstOrNull { it.name == name } ?: continue
                if (millis > 0) put(type, millis)
            }
        }
    }
}

internal class TerminalBestsStore(private val path: Path) {
    private val bests = TerminalBests()
    var readable = false
        private set

    operator fun get(type: TerminalType): Long? = bests[type]

    fun load(): Exception? {
        if (readable) return null
        val stored = try {
            JsonFiles.readRecoverable(path) { content, _ ->
                TerminalBests.decode(JsonFiles.prettyJson.decodeFromString<Map<String, Long>>(content))
            }.orEmpty()
        } catch (unreadable: IOException) {
            return unreadable
        } catch (corrupt: IllegalArgumentException) {
            readable = true
            return corrupt
        }
        bests.merge(stored)
        readable = true
        return null
    }

    fun record(solve: TerminalSolve): TerminalBestResult = bests.record(solve)

    fun clear() = bests.clear()

    fun save(): Boolean {
        if (!readable) return false
        val content = JsonFiles.prettyJson.encodeToString<Map<String, Long>>(TerminalBests.encode(bests.snapshot()))
        JsonFiles.writeAtomic(path, "gsm-terminal-pbs-", content)
        return true
    }
}

internal sealed interface GoldorSectionEvent {
    data class SectionDone(val section: Int, val millis: Long) : GoldorSectionEvent
    data class PhaseDone(val sections: List<Long>, val totalMillis: Long) : GoldorSectionEvent
}

internal class GoldorSections {
    var active = false
        private set
    val sections: List<Long> get() = finished.toList()

    private val finished = mutableListOf<Long>()
    private var phaseStartedAt = 0L
    private var sectionStartedAt = 0L
    private var endedAt: Long? = null
    private var completed = 0
    private var total = FIRST_SECTION_TOTAL
    private var gateBlown = false

    fun start(now: Long) {
        clear()
        active = true
        phaseStartedAt = now
        sectionStartedAt = now
    }

    fun terminal(current: Int, size: Int, now: Long): GoldorSectionEvent.SectionDone? {
        if (!active) return null
        if (current < completed) {
            val done = finishSection(now)
            completed = current
            total = size
            return done
        }
        completed = current
        total = size
        return if (completed == total && gateBlown) finishSection(now) else null
    }

    fun gateDestroyed(now: Long): GoldorSectionEvent.SectionDone? {
        if (!active) return null
        if (completed == total) return finishSection(now)
        gateBlown = true
        return null
    }

    fun coreOpened(now: Long): GoldorSectionEvent.PhaseDone? {
        if (!active) return null
        finishSection(now)
        active = false
        endedAt = now
        return GoldorSectionEvent.PhaseDone(sections, now - phaseStartedAt)
    }

    fun sectionElapsed(now: Long): Long? = if (active) now - sectionStartedAt else null

    fun phaseElapsed(now: Long): Long? = when {
        active -> now - phaseStartedAt
        else -> endedAt?.let { it - phaseStartedAt }
    }

    fun clear() {
        active = false
        finished.clear()
        phaseStartedAt = 0
        sectionStartedAt = 0
        endedAt = null
        resetSection()
    }

    private fun finishSection(now: Long): GoldorSectionEvent.SectionDone {
        val millis = (now - sectionStartedAt).coerceAtLeast(0)
        finished += millis
        sectionStartedAt = now
        resetSection()
        return GoldorSectionEvent.SectionDone(finished.size, millis)
    }

    private fun resetSection() {
        completed = 0
        total = FIRST_SECTION_TOTAL
        gateBlown = false
    }

    private companion object {
        const val FIRST_SECTION_TOTAL = 7
    }
}

internal class MelodyProgress {
    private var announcedRow = FIRST_ROW

    fun observe(slots: List<TerminalSlot>): Int? {
        val row = buttonRow(slots) ?: return null
        if (row <= announcedRow) return null
        announcedRow = row
        return (row - FIRST_ROW) * 25
    }

    fun clear() {
        announcedRow = FIRST_ROW
    }

    companion object {
        private const val FIRST_ROW = 1
        private const val LAST_ROW = 4
        private const val BUTTON_COLUMN = 7

        fun buttonRow(slots: List<TerminalSlot>): Int? = slots.singleOrNull {
            it.index % 9 == BUTTON_COLUMN && it.index / 9 in FIRST_ROW..LAST_ROW && it.item == "lime_terracotta"
        }?.let { it.index / 9 }
    }
}

internal fun formatTerminalSeconds(millis: Long): String {
    val clamped = millis.coerceAtLeast(0)
    return "${clamped / 1000}.${((clamped % 1000) / 10).toString().padStart(2, '0')}s"
}
