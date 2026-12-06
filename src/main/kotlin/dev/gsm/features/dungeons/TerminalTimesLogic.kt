package dev.gsm.features.dungeons

import dev.gsm.util.SortedMapStore
import dev.gsm.util.stripFormatting
import kotlinx.serialization.builtins.serializer
import java.io.IOException
import java.nio.file.Path

internal enum class TerminalType(val label: String, val rows: Int) {
    PANES("Correct Panes", 5),
    RUBIX("Change Colors", 5),
    NUMBERS("Click in Order", 4),
    STARTS_WITH("Starts With", 5),
    SELECT("Select All", 6),
    MELODY("Melody", 6);

    val chestSize: Int get() = rows * 9

    fun matchesWindow(rowCount: Int, totalSlots: Int, chestSlots: Int): Boolean =
        rowCount == rows && chestSlots == chestSize && totalSlots == chestSize + PLAYER_INVENTORY_SLOTS

    companion object {
        private const val PLAYER_INVENTORY_SLOTS = 36
        private val startsWith = Regex("""What starts with: '[A-Za-z]'\?""")
        private val select = Regex("""Select all the [A-Za-z ]+ items!""")

        fun fromTitle(title: String): TerminalType? {
            val plain = stripFormatting(title).trim()
            return when {
                plain == "Correct all the panes!" -> PANES
                plain == "Change all to same color!" -> RUBIX
                plain == "Click in order!" -> NUMBERS
                plain == "Click the button on time!" -> MELODY
                startsWith.matches(plain) -> STARTS_WITH
                select.matches(plain) -> SELECT
                else -> null
            }
        }
    }
}

internal object TerminalChat {
    fun terminalSolver(raw: String): String? =
        GoldorTaskChat.parse(raw)?.takeIf { it.kind == GoldorTaskKind.TERMINAL }?.player
}

internal data class TerminalSolve(val type: TerminalType, val millis: Long)

internal class TerminalTimer {
    private data class OpenTerminal(val type: TerminalType, val openedAt: Long, val closedAt: Long? = null)

    private var lastOpened: OpenTerminal? = null

    fun opened(type: TerminalType, now: Long) {
        lastOpened = OpenTerminal(type, now)
    }

    fun closed(now: Long) {
        val terminal = lastOpened ?: return
        if (terminal.closedAt == null) lastOpened = terminal.copy(closedAt = now)
    }

    fun solved(now: Long): TerminalSolve? {
        val terminal = lastOpened ?: return null
        lastOpened = null
        val closed = terminal.closedAt
        if (closed != null && now - closed > CLOSE_CHAT_GRACE_MS) return null
        return TerminalSolve(terminal.type, ((closed ?: now) - terminal.openedAt).coerceAtLeast(0))
    }

    fun clear() {
        lastOpened = null
    }

    private companion object {
        const val CLOSE_CHAT_GRACE_MS = 2_000L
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

internal class TerminalBestsStore(resolvePath: () -> Path) {
    constructor(path: Path) : this({ path })

    private val data by lazy {
        SortedMapStore(resolvePath(), "gsm-terminal-pbs-", Long.serializer(), Map<String, Long>::isEmpty)
    }
    private val bests = TerminalBests()
    var readable = false
        private set

    operator fun get(type: TerminalType): Long? = bests[type]

    fun load(): Exception? {
        if (readable) return null
        val stored = try {
            TerminalBests.decode(data.load())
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
        data.save(TerminalBests.encode(bests.snapshot()))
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
    private var gateBlown = false
    private var lastProgress: Pair<Int, Int>? = null

    fun start(now: Long) {
        clear()
        active = true
        phaseStartedAt = now
        sectionStartedAt = now
    }

    fun terminal(current: Int, size: Int, now: Long): GoldorSectionEvent.SectionDone? {
        val total = sectionTotals.getOrNull(finished.size) ?: return null
        if (!active || current !in 1..size || lastProgress == (current to size)) return null
        if (size != total || current < completed) {
            val nextTotal = sectionTotals.getOrNull(finished.size + 1) ?: return null
            if (size != nextTotal || current >= completed) return null
            if (size == total && (current != 1 || completed != total && !gateBlown)) return null
            val done = finishSection(now)
            completed = current
            lastProgress = current to size
            return done
        }
        completed = current
        lastProgress = current to size
        return if (completed == total && gateBlown) finishSection(now) else null
    }

    fun gateDestroyed(now: Long): GoldorSectionEvent.SectionDone? {
        if (!active || finished.size >= sectionTotals.lastIndex) return null
        val total = sectionTotals[finished.size]
        if (completed == total) return finishSection(now)
        gateBlown = true
        return null
    }

    fun coreOpened(now: Long): GoldorSectionEvent.PhaseDone? {
        if (!active) return null
        if (finished.size < sectionTotals.size) finishSection(now)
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
        lastProgress = null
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
        gateBlown = false
    }

    private companion object {
        val sectionTotals = listOf(7, 8, 7, 7)
    }
}

internal class MelodyProgress {
    private var announcedRow = FIRST_ROW

    fun observe(slots: List<TerminalSlot>): Int? {
        val row = buttonRow(slots) ?: return null
        if (row <= announcedRow) return null
        announcedRow = row
        return when (row) {
            2 -> 33
            3 -> 67
            else -> null
        }
    }

    fun clear() {
        announcedRow = FIRST_ROW
    }

    companion object {
        private const val FIRST_ROW = 1
        private const val LAST_ROW = 3
        private const val BUTTON_COLUMN = 7
        private val buttonItems = setOf("lime_terracotta", "red_terracotta")

        fun buttonRow(slots: List<TerminalSlot>): Int? {
            if (slots.any { it.item in buttonItems && (it.index % 9 != BUTTON_COLUMN || it.index / 9 !in FIRST_ROW..LAST_ROW) }) return null
            return slots.singleOrNull {
                it.index % 9 == BUTTON_COLUMN && it.index / 9 in FIRST_ROW..LAST_ROW && it.item == "lime_terracotta"
            }?.let { it.index / 9 }
        }

        fun stageMessage(percent: Int, msg33: String, msg67: String): String? = when (percent) {
            33 -> msg33.trim().ifEmpty { null }
            67 -> msg67.trim().ifEmpty { null }
            else -> null
        }
    }
}

internal class TeamMelodyTracker {
    data class Entry(val player: String, val percent: Int, val updatedAt: Long)

    private val active = linkedMapOf<String, Entry>()

    fun onPartyChat(raw: String, now: Long, selfName: String?): Entry? {
        val clean = stripFormatting(raw).trim()
        val match = partyMessage.matchEntire(clean) ?: return null
        val sender = match.groupValues[1]
        if (selfName != null && sender.equals(selfName, ignoreCase = true)) return null
        val body = match.groupValues[2].trim()
        val percent = parseProgress(body) ?: return null
        val entry = Entry(sender, percent, now)
        active[sender.lowercase()] = entry
        return entry
    }

    fun onTerminalComplete(player: String) {
        active.remove(player.lowercase())
    }

    fun entries(now: Long): List<Entry> {
        active.values.removeAll { now - it.updatedAt > STALE_MS }
        return active.values.toList()
    }

    fun clear() = active.clear()

    companion object {
        private const val STALE_MS = 20_000L
        private val partyMessage = Regex("""Party > (?:\[[^]]*]\s*)?(\w{1,16})(?: [ቾ⚒])?: ?(.+)""")
        private val percentPattern = Regex("""\b(0|25|33|50|66|67|75|100)%""")
        private val fractionPattern = Regex("""\b([0-4])\s*/\s*(3|4)\b""")
        private val standalonePercents = setOf(25, 33, 50, 66, 67, 75)

        fun parseProgress(body: String): Int? {
            val lower = body.lowercase()
            val hasMelodyWord = "melody" in lower || "mel" == lower
            val pct = percentPattern.find(lower)?.groupValues?.get(1)?.toIntOrNull()
            val frac = fractionPattern.find(lower)?.let { match ->
                val num = match.groupValues[1].toIntOrNull() ?: return@let null
                val den = match.groupValues[2].toIntOrNull() ?: return@let null
                if (num > den) null else Math.round(num * 100.0 / den).toInt()
            }
            val parsed = pct ?: frac
            if (parsed != null && (hasMelodyWord || parsed in standalonePercents)) return parsed
            return if (hasMelodyWord) 0 else null
        }
    }
}

internal fun formatTerminalTimestamp(phaseMillis: Long, sectionMillis: Long?): String = buildString {
    append(" (")
    append(formatTerminalSeconds(phaseMillis))
    if (sectionMillis != null) {
        append(" | ")
        append(formatTerminalSeconds(sectionMillis))
    }
    append(')')
}

internal fun formatTerminalSeconds(millis: Long): String {
    val clamped = millis.coerceAtLeast(0)
    return "${clamped / 1000}.${((clamped % 1000) / 10).toString().padStart(2, '0')}s"
}
