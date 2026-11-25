package dev.gsm.util

fun nowMs(): Long = System.nanoTime() / 1_000_000

private val durationParts = Regex("""(?:(\d+)m)?\s*(?:(\d+(?:\.\d+)?)s)?""")

internal fun parseDurationMillis(text: String): Long? {
    val match = durationParts.matchEntire(text.trim()) ?: return null
    val (minutes, seconds) = match.destructured
    if (minutes.isEmpty() && seconds.isEmpty()) return null
    val millis = (minutes.toDoubleOrNull() ?: 0.0) * 60_000 + (seconds.toDoubleOrNull() ?: 0.0) * 1_000
    return millis.takeIf { it.isFinite() && it < Long.MAX_VALUE }?.toLong()
}
