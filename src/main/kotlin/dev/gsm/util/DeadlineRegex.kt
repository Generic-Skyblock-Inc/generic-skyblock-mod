package dev.gsm.util

internal enum class TimedMatch { MATCHED, NOT_MATCHED, TIMED_OUT }

internal object DeadlineRegex {
    fun containsMatchIn(pattern: Regex, text: CharSequence, timeoutNanos: Long): TimedMatch =
        guarded(timeoutNanos) { deadline -> pattern.containsMatchIn(DeadlineText(text, deadline)) }

    fun matches(pattern: Regex, text: CharSequence, timeoutNanos: Long): TimedMatch =
        guarded(timeoutNanos) { deadline -> pattern.matches(DeadlineText(text, deadline)) }

    private inline fun guarded(timeoutNanos: Long, match: (Long) -> Boolean): TimedMatch = try {
        if (match(System.nanoTime() + timeoutNanos)) TimedMatch.MATCHED else TimedMatch.NOT_MATCHED
    } catch (_: MatchTimeout) {
        TimedMatch.TIMED_OUT
    }

    private class MatchTimeout : RuntimeException(null, null, false, false)

    private class DeadlineText(private val text: CharSequence, private val deadlineNanos: Long) : CharSequence {
        override val length: Int get() = text.length

        override fun get(index: Int): Char {
            if (System.nanoTime() - deadlineNanos > 0) throw MatchTimeout()
            return text[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            DeadlineText(text.subSequence(startIndex, endIndex), deadlineNanos)

        override fun toString(): String = text.toString()
    }
}
