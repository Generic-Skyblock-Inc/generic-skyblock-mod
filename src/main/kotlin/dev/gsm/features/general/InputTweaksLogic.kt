package dev.gsm.features.general

import kotlin.math.sign

internal class CursorMemory {
    private data class Saved(val x: Double, val y: Double, val windowWidth: Int, val windowHeight: Int, val at: Long)

    private var saved: Saved? = null

    fun grabbed(x: Double, y: Double, windowWidth: Int, windowHeight: Int, now: Long) {
        saved = Saved(x, y, windowWidth, windowHeight, now)
    }

    fun forget() {
        saved = null
    }

    fun released(windowWidth: Int, windowHeight: Int, now: Long, windowMillis: Long): Pair<Double, Double>? {
        val last = saved ?: return null
        saved = null
        if (now - last.at > windowMillis || last.windowWidth != windowWidth || last.windowHeight != windowHeight) return null
        return last.x to last.y
    }
}

internal class TooltipScroll {
    var offset = 0
        private set
    private var minOffset = 0
    private var maxOffset = 0
    private var renderedAt = Long.MIN_VALUE
    private var hovered: Any? = null

    fun hover(key: Any?) {
        if (key == hovered) return
        hovered = key
        offset = 0
    }

    fun rendered(top: Int, height: Int, screenHeight: Int, now: Long): Int {
        if (now - renderedAt > IDLE_RESET_MS) offset = 0
        renderedAt = now
        maxOffset = (EDGE - top).coerceAtLeast(0)
        minOffset = -(top + height + EDGE - screenHeight).coerceAtLeast(0)
        offset = offset.coerceIn(minOffset, maxOffset)
        return offset
    }

    fun scroll(amount: Double, now: Long): Boolean {
        if (amount == 0.0 || now - renderedAt > IDLE_RESET_MS || minOffset == maxOffset) return false
        offset = (offset + amount.sign.toInt() * STEP).coerceIn(minOffset, maxOffset)
        return true
    }

    private companion object {
        const val STEP = 12
        const val EDGE = 4
        const val IDLE_RESET_MS = 250L
    }
}
