package dev.gsm.features.dungeons

import dev.gsm.util.nowMs
import net.minecraft.core.BlockPos

internal sealed interface SimonOutcome {
    data object Broken : SimonOutcome
    data class Completed(val millis: Long) : SimonOutcome
}

internal class SimonRunTracker(private val clock: () -> Long = ::nowMs) {
    private var firstStartAt: Long? = null
    private var joinedLate = false
    private var ticksSinceStart = 0
    private var idleTicks = 0
    private val lanterns = mutableSetOf<BlockPos>()
    private var confirmed = 0
    private var finished = false
    private var patternOver = false
    private var pastFirstPattern = false
    private var gridUp = false
    private var settleTicks = 0
    private var endedAt = 0L
    private var deviceLineTicks = 0
    private var restarted = false

    fun startPressed() {
        if (completing()) return
        if (firstStartAt == null && !joinedLate) firstStartAt = clock()
        val failedPattern = patternOver && settleTicks > 0 && !finished
        if (ticksSinceStart > SKIP_TICKS && lanterns.isNotEmpty() && (pastFirstPattern || failedPattern)) restarted = true
        resetAttempt()
        ticksSinceStart = 0
    }

    fun lanternLit(slot: BlockPos) {
        if (firstStartAt == null && !joinedLate) {
            if (idleTicks >= SETTLE_TICKS) firstStartAt = clock() else joinedLate = true
        }
        if (patternOver) {
            pastFirstPattern = lanterns.isNotEmpty()
            patternOver = false
            finished = false
            confirmed = 0
            lanterns.clear()
        }
        lanterns += slot
        idleTicks = 0
        settleTicks = SETTLE_TICKS
    }

    fun gridShown(shown: Boolean) {
        if (shown == gridUp) return
        gridUp = shown
        if (shown) {
            if (!patternOver) settleTicks = 0
            return
        }
        if (!finished) endedAt = clock()
        patternOver = true
        settleTicks = SETTLE_TICKS
    }

    fun pressed(index: Int, lastIndex: Int) {
        if (finished || index != confirmed) return
        confirmed++
        if (confirmed <= lastIndex) return
        finished = true
        patternOver = true
        endedAt = clock()
        settleTicks = SETTLE_TICKS
    }

    fun deviceCompleted() {
        deviceLineTicks = DEVICE_LINE_TICKS
        if (patternOver && settleTicks == 0) settleTicks = SETTLE_TICKS
    }

    fun tick(): SimonOutcome? {
        ticksSinceStart++
        if (deviceLineTicks > 0) deviceLineTicks--
        idleTicks = if (gridUp) 0 else idleTicks + 1
        if (restarted) {
            restarted = false
            return SimonOutcome.Broken
        }
        if (settleTicks == 0 || --settleTicks > 0) return null
        if (completing()) {
            val millis = firstStartAt?.let { endedAt - it }
            clear()
            return millis?.let(SimonOutcome::Completed)
        }
        if (gridUp || finished || lanterns.isEmpty() || deviceLineTicks > 0) return null
        resetAttempt()
        return SimonOutcome.Broken
    }

    fun interrupt() {
        resetAttempt()
        gridUp = false
        idleTicks = 0
        deviceLineTicks = 0
        restarted = false
    }

    fun clear() {
        interrupt()
        firstStartAt = null
        joinedLate = false
    }

    private fun completing(): Boolean = patternOver && deviceLineTicks > 0 && lanterns.size >= FINAL_LANTERNS

    private fun resetAttempt() {
        lanterns.clear()
        confirmed = 0
        finished = false
        patternOver = false
        pastFirstPattern = false
        settleTicks = 0
    }

    private companion object {
        const val SKIP_TICKS = 40
        const val SETTLE_TICKS = 20
        const val DEVICE_LINE_TICKS = 40
        const val FINAL_LANTERNS = 4
    }
}
