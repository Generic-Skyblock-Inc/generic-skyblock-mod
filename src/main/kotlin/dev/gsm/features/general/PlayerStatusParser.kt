package dev.gsm.features.general

import dev.gsm.core.skyblock.CurrencyLines
import dev.gsm.util.cleanText
import kotlin.time.Duration
import kotlin.time.DurationUnit
import kotlin.time.toDuration

internal object PlayerStatusParser {
    sealed interface Buff {
        data object Inactive : Buff
        data class Active(val text: String, val remaining: Duration) : Buff
    }

    data class Status(val purse: Double?, val bits: Long?, val cookie: Buff?, val godPotion: Buff?)

    private const val GOD_POTION_ACTIVE = "You have a God Potion active!"
    private val cookieHeading = Regex("""Cookie Buff:?""", RegexOption.IGNORE_CASE)
    private val effectsHeading = Regex("""Active Effects(?::|: \(\d+\))?""", RegexOption.IGNORE_CASE)
    private val durationPart = Regex(
        """(\d+)\s*(days?|hours?|minutes?|mins?|seconds?|secs?|[dhms])\s*""", RegexOption.IGNORE_CASE,
    )

    fun parse(scoreboardLines: List<String>, tabLines: List<String>): Status {
        val scoreboard = scoreboardLines.map(::cleanText)
        val tab = tabLines.map(::cleanText)
        val cookieIndex = tab.indexOfFirst(cookieHeading::matches)
        val cookie = if (cookieIndex >= 0) {
            val text = tab.after(cookieIndex)
            if (text.startsWith("Not", ignoreCase = true)) Buff.Inactive else readDuration(text)
        } else null
        val potionIndex = tab.indexOfFirst { it.startsWith(GOD_POTION_ACTIVE, ignoreCase = true) }
        val godPotion = when {
            potionIndex >= 0 -> readDuration(tab[potionIndex].drop(GOD_POTION_ACTIVE.length).trim().ifEmpty {
                tab.after(potionIndex)
            })
            cookieIndex >= 0 || tab.any(effectsHeading::matches) -> Buff.Inactive
            else -> null
        }
        return Status(
            scoreboard.firstNotNullOfOrNull(CurrencyLines::purse),
            scoreboard.firstNotNullOfOrNull(CurrencyLines::bits) ?: tab.firstNotNullOfOrNull(CurrencyLines::bits),
            cookie,
            godPotion,
        )
    }

    private fun List<String>.after(index: Int): String =
        asSequence().drop(index + 1).firstOrNull(String::isNotEmpty).orEmpty()

    private fun readDuration(text: String): Buff.Active? {
        if (text.isEmpty()) return null
        var offset = 0
        var remaining = Duration.ZERO
        while (offset < text.length) {
            val part = durationPart.matchAt(text, offset) ?: return null
            val amount = part.groupValues[1].toLongOrNull() ?: return null
            val unit = when (part.groupValues[2].first().lowercaseChar()) {
                'd' -> DurationUnit.DAYS
                'h' -> DurationUnit.HOURS
                'm' -> DurationUnit.MINUTES
                else -> DurationUnit.SECONDS
            }
            remaining += amount.toDuration(unit)
            offset = part.range.last + 1
        }
        return if (remaining.isFinite()) Buff.Active(text, remaining) else null
    }
}

internal class ClientTpsTracker {
    private val ticks = ArrayDeque<Long>()

    var rate: Double? = null
        private set

    fun tick(nowMs: Long) {
        if (ticks.lastOrNull()?.let { nowMs < it } == true) reset()
        while (ticks.isNotEmpty() && nowMs - ticks.first() > WINDOW_MS) ticks.removeFirst()
        ticks.addLast(nowMs)

        val elapsed = nowMs - ticks.first()
        rate = if (elapsed >= MIN_SAMPLE_MS) ((ticks.size - 1) * 1000.0 / elapsed).coerceAtMost(20.0) else null
    }

    fun reset() {
        ticks.clear()
        rate = null
    }

    private companion object {
        const val WINDOW_MS = 5_000L
        const val MIN_SAMPLE_MS = 1_000L
    }
}
