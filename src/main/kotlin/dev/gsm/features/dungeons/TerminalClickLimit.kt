package dev.gsm.features.dungeons

import kotlin.math.abs

internal class TerminalClickWindow {
    private val unanswered = ArrayDeque<Int>()
    private val accepted = ArrayDeque<Int>()
    private val roundTrips = ArrayDeque<Int>()

    fun remaining(tick: Int): Int {
        val fastestTrip = roundTrips.minOrNull() ?: 0
        val usualTrip = if (roundTrips.isEmpty()) 0 else roundTrips.sorted()[roundTrips.size / 2]
        while (unanswered.isNotEmpty() && tick - unanswered.first() >= usualTrip + UNANSWERED_TICKS) unanswered.removeFirst()
        val stillCounted = accepted.count { tick + fastestTrip - it < WINDOW_TICKS }
        return (LIMIT - unanswered.size - stillCounted).coerceIn(0, LIMIT)
    }

    fun sent(tick: Int) {
        unanswered.addLast(tick)
        while (unanswered.size > SENT_HISTORY) unanswered.removeFirst()
    }

    fun accepted(tick: Int) {
        val sentAt = unanswered.removeFirstOrNull() ?: return
        accepted.addLast(tick)
        while (accepted.size > ANSWER_HISTORY) accepted.removeFirst()
        roundTrips.addLast(tick - sentAt)
        while (roundTrips.size > ANSWER_HISTORY) roundTrips.removeFirst()
    }

    fun clear() {
        unanswered.clear()
        accepted.clear()
        roundTrips.clear()
    }

    companion object {
        const val LIMIT = 5
        private const val WINDOW_TICKS = 10
        private const val UNANSWERED_TICKS = 3
        private const val SENT_HISTORY = 16
        private const val ANSWER_HISTORY = 8
    }
}

internal class TerminalClickBudget {
    private val window = TerminalClickWindow()
    private var tick = 0
    private var completionPlings = 0

    val remaining: Int get() = window.remaining(tick)
    val spent: Boolean get() = remaining == 0

    fun serverTick() {
        tick++
        completionPlings = 0
    }

    fun completionLine() {
        completionPlings++
    }

    fun pling() {
        if (completionPlings > 0) completionPlings-- else window.accepted(tick)
    }

    fun clickSent() = window.sent(tick)

    fun clear() {
        window.clear()
        tick = 0
        completionPlings = 0
    }

    companion object {
        private const val PLING_VOLUME = 7.9f
        private const val PLING_PITCH = 4.047619f
        private const val PITCH_TOLERANCE = 0.01f

        fun isClickPling(volume: Float, pitch: Float): Boolean =
            volume >= PLING_VOLUME && abs(pitch - PLING_PITCH) < PITCH_TOLERANCE

        fun isCompletionLine(raw: String): Boolean {
            if (GoldorTaskChat.parse(raw) != null) return true
            val message = DungeonBossParser.parse(raw)
            return message == DungeonBossMessage.GateDestroyed || message == DungeonBossMessage.CoreOpening
        }
    }
}
