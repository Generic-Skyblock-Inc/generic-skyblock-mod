package dev.gsm.features.rift

import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.util.JsonFiles
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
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
        return part.findAll(trimmed).sumOf { match ->
            val amount = match.groupValues[1].toLong()
            when (match.groupValues[2]) {
                "h" -> amount * 3_600_000
                "m" -> amount * 60_000
                else -> amount * 1_000
            }
        }
    }

    fun format(ms: Long): String {
        val total = ms.coerceAtLeast(0) / 1000
        val hours = total / 3600
        val minutes = total % 3600 / 60
        val seconds = total % 60
        return when {
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m ${seconds}s"
            else -> "${seconds}s"
        }
    }
}

internal class RiftTimer {
    private data class Change(val deltaMs: Long, val atMs: Long)

    var currentMs: Long? = null
        private set
    var maxMs = 0L
        private set
    private val changes = ArrayDeque<Change>()

    fun onActionbar(raw: String, now: Long): Boolean {
        val time = actionbarTime.find(stripFormatting(raw))?.groupValues?.get(1)?.let(RiftDurations::parse) ?: return false
        val previous = currentMs
        if (previous == time) return false
        currentMs = time
        if (time > maxMs) maxMs = time
        if (previous != null && time != maxMs) {
            val delta = time - previous + TICK_MS
            if (abs(delta) >= MIN_CHANGE_MS) changes.addLast(Change(delta, now))
        }
        return true
    }

    fun lines(now: Long, showMax: Boolean): List<String> {
        val current = currentMs ?: return emptyList()
        while (changes.isNotEmpty() && now - changes.first().atMs > CHANGE_VISIBLE_MS) changes.removeFirst()
        val head = buildString {
            append("Rift time: ").append(RiftDurations.format(current))
            if (showMax && maxMs > 0) {
                append(" / ").append(RiftDurations.format(maxMs))
                append(String.format(Locale.ROOT, " (%.0f%%)", current * 100.0 / maxMs))
            }
        }
        return listOf(head) + changes.map { (if (it.deltaMs > 0) "+" else "-") + RiftDurations.format(abs(it.deltaMs)) }
    }

    fun reset() {
        currentMs = null
        maxMs = 0
        changes.clear()
    }

    private companion object {
        const val TICK_MS = 1_000L
        const val MIN_CHANGE_MS = 2_000L
        const val CHANGE_VISIBLE_MS = 4_000L
        val actionbarTime = Regex("""((?:\d+[hms]\s*)+)ф Left""")
    }
}

internal class MotesSession {
    var motes: Long? = null
        private set
    private var firstLifetime: Long? = null
    private var lifetime: Long? = null
    private var startedAtMs: Long? = null

    fun onScoreboard(lines: List<String>) {
        lines.firstNotNullOfOrNull { sidebarMotes.matchEntire(stripFormatting(it).trim()) }?.let {
            motes = SkyBlockNumbers.parseGroupedLong(it.groupValues[1])
        }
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

    fun lines(now: Long): List<String> = buildList {
        motes?.let { add("Motes: ${String.format(Locale.ROOT, "%,d", it)}") }
        val gained = gained()
        if (gained != null) {
            val rate = perHour(now)?.let { " (${String.format(Locale.ROOT, "%,d", it)}/h)" }.orEmpty()
            add("Session: +${String.format(Locale.ROOT, "%,d", gained)}$rate")
        }
    }

    fun reset() {
        motes = null
        firstLifetime = null
        lifetime = null
        startedAtMs = null
    }

    private companion object {
        const val MIN_RATE_MS = 60_000L
        val sidebarMotes = Regex("""Motes: ([\d,]+)""")
        val lifetimeMotes = Regex("""Lifetime Motes: ([\d,]+)""")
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

internal class RiftRemindersStore(private val path: Path) {
    fun load(): RiftReminders = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString(RiftReminders.serializer(), content)
    } ?: RiftReminders()

    fun save(reminders: RiftReminders) {
        JsonFiles.writeAtomic(path, "gsm-rift-", JsonFiles.prettyJson.encodeToString(RiftReminders.serializer(), reminders))
    }
}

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

    fun lines(): List<String> {
        if (total == 0) return emptyList()
        val parts = Vermin.entries.mapNotNull { vermin -> counts[vermin]?.let { "${vermin.label} $it" } }
        return listOf("Vermin: $total · ${parts.joinToString(" · ")}")
    }

    fun reset() = counts.clear()

    private companion object {
        val vacuumed = Regex("""You vacuumed an? .*?\b(Silverfish|Spider|Fly)\b""")
    }
}
