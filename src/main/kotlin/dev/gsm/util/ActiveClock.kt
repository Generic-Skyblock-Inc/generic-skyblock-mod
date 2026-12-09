package dev.gsm.util

internal class ActiveClock(private val pauseAfterMs: Long) {
    private var lastActivity: Long? = null
    private var sampledAt: Long? = null
    var elapsed = 0L
        private set

    val running: Boolean get() = lastActivity != null
    val lastActivityAt: Long? get() = lastActivity

    fun activity(now: Long, activeSince: Long? = null) {
        if (activeSince == null) {
            tick(now)
        } else {
            val previous = sampledAt ?: activeSince
            if (previous < activeSince) tick(activeSince)
            elapsed += (now - maxOf(previous, activeSince)).coerceAtLeast(0L)
            sampledAt = now
        }
        lastActivity = now
    }

    fun tick(now: Long) {
        val last = lastActivity
        val previous = sampledAt
        if (last != null && previous != null) {
            val until = last + pauseAfterMs
            elapsed += (minOf(now, until) - previous).coerceAtLeast(0)
            if (now >= until) lastActivity = null
        }
        sampledAt = now
    }

    fun pause() {
        lastActivity = null
        sampledAt = null
    }

    fun reset() {
        pause()
        elapsed = 0
    }
}

private const val MIN_RATE_MS = 30_000L

internal fun hourlyRate(amount: Double, elapsedMs: Long, minElapsedMs: Long = MIN_RATE_MS): Double? =
    if (elapsedMs < minElapsedMs) null else amount * 3_600_000 / elapsedMs

internal fun perHour(amount: Number, elapsedMs: Long, minElapsedMs: Long = MIN_RATE_MS): Long? =
    hourlyRate(amount.toDouble(), elapsedMs, minElapsedMs)?.toLong()
