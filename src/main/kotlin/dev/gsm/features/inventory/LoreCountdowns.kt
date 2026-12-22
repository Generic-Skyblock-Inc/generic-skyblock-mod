package dev.gsm.features.inventory

import dev.gsm.util.stripFormatting
import dev.gsm.util.sumDurationTokens
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object LoreCountdowns {
    private val labels = linkedMapOf(
        "Starting in:" to "Starts", "Starts in:" to "Starts", "Interest in:" to "Interest", "Until interest:" to "Interest",
        "Auction ends in:" to "Ends", "Event ends in:" to "Ends", "Ends in:" to "Ends", "Time Remaining:" to "Ends",
        "Remaining:" to "Ends", "Time left:" to "Ends", "Ends:" to "Finishes", "On cooldown:" to "Available",
        "Resets in:" to "Resets", "Until ready:" to "Ready", "Next Stage:" to "Next stage", "Time until:" to "Happens",
    )
    private val duration = Regex(
        """^\s*((?:\d+\s?(?:years?|y|days?|d|hours?|h|minutes?|m|seconds?|s)\b[\s,]*)+)$""",
        RegexOption.IGNORE_CASE,
    )
    private val part = Regex("""(\d+)\s?([a-z]+)""", RegexOption.IGNORE_CASE)
    private val sameWeek: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.ENGLISH)
    private val later: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH)

    fun endLine(rawLine: String, now: ZonedDateTime): String? {
        val line = stripFormatting(rawLine).trim()
        val (prefix, label) = labels.entries.firstOrNull { line.startsWith(it.key) } ?: return null
        val remaining = remaining(line.removePrefix(prefix)) ?: return null
        val end = now.plus(remaining)
        val format = if (remaining < Duration.ofDays(DAYS_IN_WEEK)) sameWeek else later
        return "$label at ${format.format(end)}"
    }

    fun remaining(text: String): Duration? {
        val tokens = duration.find(text)?.groupValues?.get(1) ?: return null
        return sumDurationTokens(part.findAll(tokens))?.takeIf { it != 0L }?.let(Duration::ofMillis)
    }

    private const val DAYS_IN_WEEK = 7L
}
