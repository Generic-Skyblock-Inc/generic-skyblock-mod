package dev.gsm.util

import java.util.Locale

fun nowMs(): Long = System.nanoTime() / 1_000_000

private val durationParts = Regex("""(?:(\d+)m)?\s*(?:(\d+(?:\.\d+)?)s)?""")

internal fun parseDurationMillis(text: String): Long? {
    val match = durationParts.matchEntire(text.trim()) ?: return null
    val (minutes, seconds) = match.destructured
    if (minutes.isEmpty() && seconds.isEmpty()) return null
    val millis = (minutes.toDoubleOrNull() ?: 0.0) * 60_000 + (seconds.toDoubleOrNull() ?: 0.0) * 1_000
    return millis.takeIf { it.isFinite() && it < Long.MAX_VALUE }?.toLong()
}

internal enum class ShortTimeUnit(val suffix: Char, val seconds: Long) {
    YEARS('y', 365 * 86_400L),
    DAYS('d', 86_400L),
    HOURS('h', 3_600L),
    MINUTES('m', 60L),
    SECONDS('s', 1L);

    val millis: Long get() = seconds * 1_000

    companion object {
        fun fromLabel(label: String): ShortTimeUnit = entries.firstOrNull { it.suffix == label.firstOrNull()?.lowercaseChar() } ?: SECONDS
    }
}

internal fun sumDurationTokens(tokens: Sequence<MatchResult>): Long? {
    var total: Long? = null
    for (token in tokens) {
        val amount = token.groupValues[1].toLongOrNull() ?: return null
        val multiplier = ShortTimeUnit.fromLabel(token.groupValues[2]).millis
        val previous = total ?: 0L
        if (amount < 0 || amount > (Long.MAX_VALUE - previous) / multiplier) return null
        total = previous + amount * multiplier
    }
    return total
}

internal fun formatShortDuration(
    totalSeconds: Long,
    largest: ShortTimeUnit = ShortTimeUnit.DAYS,
    smallest: ShortTimeUnit = ShortTimeUnit.SECONDS,
): String {
    val units = ShortTimeUnit.entries.subList(largest.ordinal, smallest.ordinal + 1)
    val leading = units.firstOrNull { totalSeconds >= it.seconds } ?: smallest
    val text = "${totalSeconds / leading.seconds}${leading.suffix}"
    val trailing = units.getOrNull(units.indexOf(leading) + 1) ?: return text
    return "$text ${totalSeconds % leading.seconds / trailing.seconds}${trailing.suffix}"
}

internal fun formatRemaining(millis: Long): String {
    if (millis <= 0) return "now"
    return formatShortDuration((millis + 999) / 1000)
}

internal fun formatShortDurationToMinutes(millis: Long, largest: ShortTimeUnit = ShortTimeUnit.DAYS): String {
    val seconds = millis.coerceAtLeast(0) / 1000
    return if (seconds < 60) "${seconds}s" else formatShortDuration(seconds, largest, ShortTimeUnit.MINUTES)
}

internal fun formatSecondsHundredths(millis: Long): String {
    val clamped = millis.coerceAtLeast(0)
    return "${clamped / 1000}.${(clamped % 1000 / 10).toString().padStart(2, '0')}s"
}

internal fun formatSecondsTenths(millis: Long): String = String.format(Locale.ROOT, "%.1fs", millis / 1000.0)
