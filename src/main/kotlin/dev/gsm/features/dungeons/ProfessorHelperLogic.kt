package dev.gsm.features.dungeons

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.stripFormatting

internal class FireFreezeTimer {
    private var ticksLeft: Int? = null

    fun observeChat(raw: String): Boolean {
        if (stripFormatting(raw).trim() != GUARDIANS_WEAKNESS) return false
        ticksLeft = COUNTDOWN_TICKS
        return true
    }

    fun tick(): Boolean {
        val left = ticksLeft ?: return false
        val next = left - 1
        ticksLeft = if (next <= -NOW_TICKS) null else next
        return next == 0
    }

    fun hudLine(): HudLine? {
        val left = ticksLeft ?: return null
        return if (left > 0) countdownLine(tickSeconds(left)) else nowLine()
    }

    fun clear() {
        ticksLeft = null
    }

    companion object {
        const val GUARDIANS_WEAKNESS = "[BOSS] The Professor: Oh? You found my Guardians' one weakness?"
        const val COUNTDOWN_TICKS = 114
        const val NOW_TICKS = 100

        fun countdownLine(time: String): HudLine =
            HudLine(listOf(HudSpan("Fire Freeze in ", HudText.LABEL), HudSpan(time, HudText.AQUA)))

        fun nowLine(): HudLine = HudLine(listOf(HudSpan("Fire Freeze ", HudText.LABEL), HudSpan("NOW", HudText.BAD)))
    }
}
