package dev.gsm.features.rift

import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.JsonFiles
import dev.gsm.util.JsonStore
import dev.gsm.util.ShortTimeUnit
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatShortDuration
import dev.gsm.util.stripFormatting
import dev.gsm.util.sumDurationTokens
import kotlinx.serialization.Serializable
import java.nio.file.Path
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

internal object RiftDurations {
    private val part = Regex("""(\d+)\s*([hms])""")
    private val whole = Regex("""(?:\d+\s*[hms]\s*)+""")

    fun parse(text: String): Long? {
        val trimmed = text.trim()
        if (!whole.matches(trimmed)) return null
        return sumDurationTokens(part.findAll(trimmed))
    }

    fun format(ms: Long): String = formatShortDuration(ms.coerceAtLeast(0) / 1000, largest = ShortTimeUnit.HOURS)
}

internal object RiftHudColors {
    const val MOTES = 0xFFFF55FF.toInt()
    private const val HIGH_PERCENT = 50.0
    private const val LOW_PERCENT = 25.0

    fun percent(percent: Double): Int = when {
        percent >= HIGH_PERCENT -> HudText.GOOD
        percent >= LOW_PERCENT -> HudText.WARN
        else -> HudText.BAD
    }
}

internal class RiftTimer {
    private data class Change(val deltaMs: Long, val atMs: Long)

    var currentMs: Long? = null
        private set
    var maxMs = 0L
        private set
    private var lastChangedAtMs: Long? = null
    private val changes = ArrayDeque<Change>()

    fun onActionbar(raw: String, now: Long): Boolean {
        val time = actionbarTime.find(stripFormatting(raw))?.groupValues?.get(1)?.let(RiftDurations::parse) ?: return false
        val previous = currentMs
        if (previous == time) return false
        val lastChange = lastChangedAtMs
        lastChangedAtMs = now
        currentMs = time
        if (time > maxMs) maxMs = time
        if (previous != null && lastChange != null) {
            val elapsed = ((now - lastChange).coerceAtLeast(0) + TICK_MS / 2) / TICK_MS * TICK_MS
            val delta = time - previous + elapsed
            if (abs(delta) >= MIN_CHANGE_MS) changes.addLast(Change(delta, now))
        }
        return true
    }

    fun lines(now: Long, showMax: Boolean): List<HudLine> {
        val current = currentMs ?: return emptyList()
        while (changes.isNotEmpty() && now - changes.first().atMs > CHANGE_VISIBLE_MS) changes.removeFirst()
        return listOf(timeLine(current, maxMs.takeIf { showMax && it > 0 })) + changes.map { changeLine(it.deltaMs) }
    }

    fun reset() {
        currentMs = null
        maxMs = 0
        lastChangedAtMs = null
        changes.clear()
    }

    companion object {
        private const val TICK_MS = 1_000L
        private const val MIN_CHANGE_MS = 2_000L
        private const val CHANGE_VISIBLE_MS = 4_000L
        private val actionbarTime = Regex("""((?:\d+[hms]\s*)+)ф Left""")

        fun timeLine(current: Long, max: Long?): HudLine {
            val line = HudText.line("Rift time", RiftDurations.format(current), HudText.AQUA)
            if (max == null) return line
            val percent = current * 100.0 / max
            return HudLine(line.spans + listOf(
                HudSpan(" / ${RiftDurations.format(max)}", HudText.MUTED),
                HudSpan(String.format(Locale.ROOT, " (%.0f%%)", percent), RiftHudColors.percent(percent)),
            ))
        }

        fun changeLine(deltaMs: Long): HudLine =
            if (deltaMs > 0) HudText.text("+" + RiftDurations.format(deltaMs), HudText.GOOD)
            else HudText.text("-" + RiftDurations.format(abs(deltaMs)), HudText.BAD)
    }
}

internal class MotesSession {
    var motes: Long? = null
        private set
    private var firstLifetime: Long? = null
    private var lifetime: Long? = null
    private var startedAtMs: Long? = null

    fun onScoreboard(lines: List<String>) {
        motes = lines.firstNotNullOfOrNull { sidebarMotes.matchEntire(stripFormatting(it).trim()) }
            ?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedLong)
    }

    fun onTab(lines: List<String>, now: Long) {
        val amount = lines.firstNotNullOfOrNull { lifetimeMotes.matchEntire(stripFormatting(it).trim()) }
            ?.let { SkyBlockNumbers.parseGroupedLong(it.groupValues[1]) } ?: return
        if (firstLifetime == null) {
            firstLifetime = amount
            startedAtMs = now
        }
        lifetime = amount
    }

    fun gained(): Long? {
        val first = firstLifetime ?: return null
        return (lifetime ?: first) - first
    }

    fun perHour(now: Long): Long? {
        val gained = gained() ?: return null
        val elapsed = now - (startedAtMs ?: return null)
        if (elapsed < MIN_RATE_MS) return null
        return gained * 3_600_000 / elapsed
    }

    fun lines(now: Long): List<HudLine> = buildList {
        motes?.let { add(motesLine(it)) }
        gained()?.let { add(sessionLine(it, perHour(now))) }
    }

    fun reset() {
        motes = null
        firstLifetime = null
        lifetime = null
        startedAtMs = null
    }

    companion object {
        private const val MIN_RATE_MS = 60_000L
        private val sidebarMotes = Regex("""Motes: ([\d,]+)""")
        private val lifetimeMotes = Regex("""Lifetime Motes: ([\d,]+)""")

        fun motesLine(motes: Long): HudLine = HudText.line("Motes", String.format(Locale.ROOT, "%,d", motes), RiftHudColors.MOTES)

        fun sessionLine(gained: Long, perHour: Long?): HudLine {
            val session = HudText.line("Session", "+${String.format(Locale.ROOT, "%,d", gained)}", RiftHudColors.MOTES)
            val rate = perHour?.let { HudSpan(" (${String.format(Locale.ROOT, "%,d", it)}/h)", HudText.MUTED) }
            return HudLine(session.spans + listOfNotNull(rate))
        }
    }
}

internal enum class KloonTerminal(val x: Double, val y: Double, val z: Double) {
    RED(-69.0, 65.0, -63.0),
    ORANGE(-44.0, 71.0, -62.0),
    YELLOW(-39.0, 71.0, -95.0),
    GREEN(-62.0, 71.0, -83.0),
    AQUA(-33.0, 70.0, -134.5),
    BLUE(-66.5, 72.0, -119.0),
    PURPLE(-89.0, 73.0, -115.0),
    PINK(-110.0, 73.0, -107.0);

    companion object {
        private const val RANGE = 8.0

        fun nearest(x: Double, y: Double, z: Double): KloonTerminal? = entries
            .map { it to (it.x - x) * (it.x - x) + (it.y - y) * (it.y - y) + (it.z - z) * (it.z - z) }
            .filter { (_, distance) -> distance < RANGE * RANGE }
            .minByOrNull { (_, distance) -> distance }
            ?.first
    }
}

internal object KloonHacking {
    const val HACKING_MENU = "Hacking"
    const val HACKING_CSI_MENU = "Hacking (As seen on CSI)"
    const val COLOR_MENU = "Hacked Terminal Color Picker"
    private const val ROW = 9
    private const val ANSWER_FIRST_SLOT = 2
    private const val ANSWER_LAST_SLOT = 6
    private const val INPUT_FIRST_ROW = 1

    enum class Mark { CORRECT, WRONG, MATCH }

    fun isHackingMenu(title: String): Boolean = stripFormatting(title).trim().let { it == HACKING_MENU || it == HACKING_CSI_MENU }

    fun isColorMenu(title: String): Boolean = stripFormatting(title).trim() == COLOR_MENU

    fun answers(names: Map<Int, String>): List<String> = (ANSWER_FIRST_SLOT..ANSWER_LAST_SLOT).map { names[it].orEmpty() }

    fun marks(names: Map<Int, String>): Map<Int, Mark> {
        val answers = answers(names)
        return buildMap {
            answers.forEachIndexed { row, answer ->
                if (answer.isEmpty()) return@forEachIndexed
                val rowStart = (row + INPUT_FIRST_ROW) * ROW
                val selected = rowStart + ANSWER_FIRST_SLOT + row
                names[selected]?.let { put(selected, if (it == answer) Mark.CORRECT else Mark.WRONG) }
                for (slot in rowStart until rowStart + ROW) {
                    if (slot != selected && names[slot] == answer) put(slot, Mark.MATCH)
                }
            }
        }
    }

    fun colorMatches(terminal: KloonTerminal, lore: List<String>): Boolean = lore.any { terminal.name in stripFormatting(it) }
}

internal object UbikCube {
    const val MENU = "Split or Steal"
    const val MENU_COOLDOWN_MS = 2 * 3_600_000L
    private val cooldown = Regex("""SPLIT! You need to wait (.+) before you can play again\.""")

    fun cooldownMs(message: String): Long? =
        cooldown.matchEntire(stripFormatting(message).trim())?.groupValues?.get(1)?.let(RiftDurations::parse)
}

@Serializable
internal data class RiftReminders(val ubikReadyAtEpochMs: Long? = null)

internal class RiftRemindersStore(path: Path) :
    JsonStore<RiftReminders>(path, "gsm-rift-", RiftReminders.serializer(), RiftReminders(), { it == RiftReminders() })

internal class TimiteTimer {
    private var holdStartMs: Long? = null
    private var lastShotMs = 0L
    private var target: Position? = null

    fun onShot(target: Position, now: Long) {
        if (this.target != target || now - lastShotMs > RELEASE_MS) holdStartMs = now
        this.target = target
        lastShotMs = now
    }

    fun remainingMs(now: Long): Long? {
        val start = holdStartMs ?: return null
        if (now - lastShotMs > RELEASE_MS) {
            holdStartMs = null
            return null
        }
        return (start + EVOLVE_MS - now).takeIf { it > 0 }
    }

    fun reset() {
        holdStartMs = null
        target = null
    }

    private companion object {
        const val RELEASE_MS = 400L
        const val EVOLVE_MS = 2_000L
    }
}

internal class AgaricusCap {
    var position: Position? = null
        private set
    private var growingSinceMs: Long? = null

    val ripe: Boolean get() = position != null && growingSinceMs == null

    fun observe(target: Position?, brown: Boolean, now: Long) {
        when {
            target == null -> Unit
            brown -> {
                if (position != target || growingSinceMs == null) growingSinceMs = now
                position = target
            }
            position == target -> growingSinceMs = null
        }
    }

    fun elapsedMs(now: Long): Long? = growingSinceMs?.let { now - it }

    fun reset() {
        position = null
        growingSinceMs = null
    }
}

internal object RiftRace {
    const val STARTED = "RIFT RACING Race started! Good luck!"
    private val finished = Regex("""RIFT RACING Race finished in \d+:\d+\.\d+!.*""")
    private const val CANCELLED = "RIFT RACING Race cancelled!"

    enum class Event { START, END }

    fun event(message: String): Event? {
        val line = stripFormatting(message).trim()
        return when {
            line == STARTED -> Event.START
            finished.matches(line) || line.startsWith(CANCELLED) -> Event.END
            else -> null
        }
    }

    @Serializable
    private data class RaceJson(val locations: List<String>)

    fun parse(content: String): List<Position> {
        val points = JsonFiles.prettyJson.decodeFromString(RaceJson.serializer(), content).locations.map { text ->
            val parts = text.split(':').map { it.trim().toDouble() }
            require(parts.size == 3 && parts.all { it.isFinite() }) { "Bad race point: $text" }
            Position(floor(parts[0]).toInt(), floor(parts[1]).toInt(), floor(parts[2]).toInt())
        }
        require(points.isNotEmpty()) { "No rift race points" }
        return points
    }
}

internal object ShyCrux {
    const val WARNING_RANGE = 8.0
    private val shyNames = setOf("I'm ugly! :(", "Eek!", "Don't look at me!", "Look away!")

    fun isShy(name: String): Boolean = stripFormatting(name).trim() in shyNames
}

internal class VerminCounter {
    enum class Vermin(val label: String) { SILVERFISH("silverfish"), SPIDER("spider"), FLY("fly") }

    private val counts = mutableMapOf<Vermin, Int>()

    val total: Int get() = counts.values.sum()

    fun onChat(raw: String): Vermin? {
        val match = vacuumed.find(stripFormatting(raw)) ?: return null
        val vermin = Vermin.valueOf(match.groupValues[1].uppercase(Locale.ROOT))
        counts.merge(vermin, 1, Int::plus)
        return vermin
    }

    fun lines(): List<HudLine> {
        if (total == 0) return emptyList()
        val parts = Vermin.entries.mapNotNull { vermin -> counts[vermin]?.let { "${vermin.label} $it" } }
        return listOf(HudLine(HudText.line("Vermin", total.toString(), HudText.GOOD).spans +
            HudSpan(", ${parts.joinToString(", ")}", HudText.MUTED)))
    }

    fun reset() = counts.clear()

    private companion object {
        val vacuumed = Regex("""You vacuumed an? .*?\b(Silverfish|Spider|Fly)\b""")
    }
}
