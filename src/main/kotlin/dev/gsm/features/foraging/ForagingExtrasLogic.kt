package dev.gsm.features.foraging

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ActiveClock
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.hourlyRate
import dev.gsm.util.stripFormatting

internal class ForagingSession {
    private val logs = linkedMapOf<String, Long>()
    private var lastSkillGain: String? = null
    private var lastActivity: Long? = null
    private val clock = ActiveClock(MAX_IDLE_MILLIS)

    var xp = 0.0
        private set
    var trees = 0
        private set
    var wholeTrees = 0.0
        private set

    val hasActivity: Boolean get() = xp > 0.0 || trees > 0 || logs.isNotEmpty()

    val totalLogs: Long get() = logs.entries.sumOf { (name, amount) -> amount * logMultiplier(name) }

    fun lastActivityAt(): Long? = lastActivity

    fun tick(now: Long) {
        clock.tick(now)
        if (!clock.running) lastSkillGain = null
    }

    fun pause(now: Long) {
        clock.tick(now)
        clock.pause()
        lastSkillGain = null
    }

    fun actionbar(text: String, now: Long) {
        val match = skillGain.find(stripFormatting(text)) ?: return
        if (match.value == lastSkillGain) return
        val amount = SkyBlockNumbers.parseGroupedDouble(match.groupValues[1]) ?: return
        lastSkillGain = match.value
        xp += amount
        activity(now)
    }

    fun chat(line: String, now: Long) {
        val match = treeGift.find(stripFormatting(line)) ?: return
        val percent = match.groupValues[1].toDoubleOrNull()?.takeIf { it in 0.0..100.0 } ?: return
        trees++
        wholeTrees += percent / 100.0
        activity(now)
    }

    fun gainedItem(name: String, amount: Long, now: Long) {
        val plain = stripFormatting(name).trim()
        if (amount <= 0 || !isLog(plain)) return
        logs[plain] = (logs[plain] ?: 0) + amount
        activity(now)
    }

    fun logValue(price: (String) -> Double?): Double = logs.entries.sumOf { (name, amount) -> (price(name) ?: 0.0) * amount }

    fun perHour(amount: Double): Double? = hourlyRate(amount, clock.elapsed)

    fun reset() {
        logs.clear()
        lastSkillGain = null
        lastActivity = null
        clock.reset()
        xp = 0.0
        trees = 0
        wholeTrees = 0.0
    }

    fun hudLines(price: (String) -> Double?): List<HudLine> {
        if (!hasActivity) return emptyList()
        return buildList {
            if (xp > 0.0) add(rateLine("foraging xp", xp, FORAGING_XP_COLOR))
            val total = totalLogs.toDouble()
            if (total > 0) add(rateLine("logs", total, HudText.VALUE))
            logValue(price).takeIf { it > 0.0 }?.let { add(rateLine("log value", it, HudText.COINS)) }
            if (trees > 0) add(treesLine(trees, wholeTrees))
        }
    }

    private fun rateLine(label: String, amount: Double, color: Int): HudLine =
        rateLine(label, formatCoins(amount), perHour(amount)?.let(::formatCoins), color)

    private fun activity(now: Long) {
        lastActivity = now
        clock.activity(now)
    }

    companion object {
        private const val MAX_IDLE_MILLIS = 60_000L
        private const val ENCHANTED_LOG_UNITS = 160L
        private const val FORAGING_XP_COLOR = 0xFF00AAAA.toInt()
        private val skillGain = Regex("""\+([\d,]+(?:\.\d+)?) Foraging \(([^)]*)\)""")
        private val treeGift = Regex("""You helped cut ([\d.]+)% of the (.+?) Tree\.""")
        private val logName = Regex("""^(?:Enchanted )?.+ (?:Log|Wood)$""")

        fun isLog(name: String): Boolean = logName.matches(name)

        fun logMultiplier(name: String): Long = if (name.startsWith("Enchanted ")) ENCHANTED_LOG_UNITS else 1L

        fun previewLines(): List<HudLine> = listOf(
            rateLine("foraging xp", "412K", "1.2M", FORAGING_XP_COLOR),
            rateLine("logs", "18.4K", "52K", HudText.VALUE),
            rateLine("log value", "210K", "610K", HudText.COINS),
            treesLine(31, 4.2),
        )

        private fun rateLine(label: String, amount: String, perHour: String?, color: Int): HudLine {
            val line = HudText.line(label, amount, color)
            return if (perHour == null) line else HudLine(line.spans + HudSpan(" ($perHour/hr)", HudText.MUTED))
        }

        private fun treesLine(trees: Int, wholeTrees: Double): HudLine = HudLine(
            HudText.line("trees", trees.toString(), HudText.GOOD).spans +
                HudSpan(" (${"%.1f".format(java.util.Locale.ROOT, wholeTrees)} whole)", HudText.MUTED),
        )
    }
}

internal object HotfLogic {
    const val MENU_TITLE = "Heart of the Forest"

    data class Perk(val name: String, val level: Int, val cost: Long?, val affordable: Boolean)

    private val levelLine = Regex("""^Level (\d+)(?:/(\d+))?""")
    private val whisperCost = Regex("""^([\d,]+) Forest Whispers$""")
    private val whispers = Regex("""Forest Whispers: ([\d,]+)""")
    private val lockedLine = Regex("""^(?:Requires .*|Click to unlock!)$""")

    fun perk(name: String, lore: List<String>): Perk? {
        val title = stripFormatting(name).trim()
        if (title == MENU_TITLE || title.isEmpty()) return null
        val plain = lore.map { stripFormatting(it).trim() }
        if (plain.any(lockedLine::matches)) return null
        val level = plain.firstNotNullOfOrNull { levelLine.find(it) }?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val costIndex = plain.indexOf("Cost")
        val cost = plain.getOrNull(costIndex + 1)?.takeIf { costIndex >= 0 }
            ?.let(whisperCost::matchEntire)?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedLong)
        val short = plain.any { it.lowercase().replace('’', '\'').contains("don't have enough") }
        return Perk(title, level, cost, cost != null && !short)
    }

    fun maxLevel(lore: List<String>): Int? =
        lore.firstNotNullOfOrNull { levelLine.find(stripFormatting(it).trim())?.groupValues?.get(2)?.toIntOrNull() }

    fun progressPercent(level: Int, maxLevel: Int): Double? {
        if (maxLevel <= 0) return null
        return (level.toDouble() * 100.0 / maxLevel.toDouble()).coerceIn(0.0, 100.0)
    }

    fun estimateMultiCost(perk: Perk, maxLevel: Int?, steps: Int = 10): Long? {
        val base = perk.cost ?: return null
        val remaining = maxLevel?.let { (it - perk.level).coerceAtLeast(1) } ?: steps
        return base * minOf(steps, remaining)
    }

    fun whispers(line: String): Long? =
        whispers.find(stripFormatting(line))?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedLong)
}

internal class HotfReminder {
    private var cheapest: HotfLogic.Perk? = null
    private var armed = false

    fun observeMenu(perks: List<HotfLogic.Perk>) {
        val next = perks.filter { it.cost != null }.minByOrNull { it.cost ?: Long.MAX_VALUE }
        cheapest = next
        armed = next != null && !next.affordable
    }

    fun observeWhispers(whispers: Long): HotfLogic.Perk? {
        val perk = cheapest ?: return null
        val cost = perk.cost ?: return null
        if (!armed || whispers < cost) return null
        armed = false
        return perk
    }

    fun reset() {
        cheapest = null
        armed = false
    }
}

internal class HoneyhiveTimer {
    var readyAt: Long? = null
        private set

    fun observe(line: String, now: Long, cooldownMillis: Long): Event? = when (stripFormatting(line).trim()) {
        LOOTED -> {
            readyAt = now + cooldownMillis
            null
        }
        QUEEN_BEE -> Event.REFILLED
        else -> null
    }

    fun due(now: Long): Boolean {
        val at = readyAt ?: return false
        if (now < at) return false
        readyAt = null
        return true
    }

    fun reset() {
        readyAt = null
    }

    enum class Event { REFILLED }

    private companion object {
        const val LOOTED = "You stick your hand into the honeyhive and feel around..."
        const val QUEEN_BEE = "QUEEN BEE! The Honeyhive instantly refilled with loot!"
    }
}
