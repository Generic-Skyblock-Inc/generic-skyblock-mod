package dev.gsm.features.dungeons.boss

import dev.gsm.features.dungeons.ticksLeft

internal class StormTimers {
    private var stormStart: Long? = null
    private var lightningAt: Long? = null

    fun stormStarted(now: Long) {
        if (stormStart != null) return
        stormStart = now
        lightningAt = now + LIGHTNING_TICKS
    }

    fun stormEnded() {
        stormStart = null
        lightningAt = null
    }

    fun padRemaining(now: Long): Int? =
        stormStart?.let { PAD_PERIOD - Math.floorMod(now - it, PAD_PERIOD.toLong()).toInt() }

    fun lightningRemaining(now: Long): Int? = ticksLeft(lightningAt, now)

    fun clear() = stormEnded()

    companion object {
        const val PAD_PERIOD = 20
        const val LIGHTNING_TICKS = 520
    }
}
