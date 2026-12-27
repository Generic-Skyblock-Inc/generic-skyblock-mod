package dev.gsm.features.inventory

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sign

internal class CursorMemory {
    private data class Saved(val x: Double, val y: Double, val windowWidth: Int, val windowHeight: Int, val at: Long)

    private var saved: Saved? = null
    private var menuRequestedAt: Long? = null

    fun menuRequested(now: Long) {
        menuRequestedAt = now
    }

    fun grabbed(x: Double, y: Double, windowWidth: Int, windowHeight: Int, now: Long) {
        saved = Saved(x, y, windowWidth, windowHeight, now)
    }

    fun forget() {
        saved = null
    }

    fun released(windowWidth: Int, windowHeight: Int, now: Long, windowMillis: Long, openingContainer: Boolean): Pair<Double, Double>? {
        val last = saved ?: return null
        saved = null
        val waitingForMenu = menuRequestedAt?.let { now - it <= REQUESTED_MENU_MS } == true
        menuRequestedAt = null
        if (!openingContainer || !waitingForMenu && now - last.at > windowMillis || last.windowWidth != windowWidth || last.windowHeight != windowHeight) return null
        return last.x to last.y
    }

    private companion object {
        const val REQUESTED_MENU_MS = 5_000L
    }
}

internal class TooltipScroll {
    var offset = 0
        private set
    private var minOffset = 0
    private var maxOffset = 0
    private var freeRange = 0..0
    private var free = false
    private var renderedAt: Long? = null
    private var hovered: Any? = null

    fun hover(key: Any?) {
        if (key == hovered) return
        hovered = key
        reset()
    }

    fun reset() {
        offset = 0
        free = false
        renderedAt = null
    }

    fun rendered(top: Int, height: Int, scale: Float, screenHeight: Int, now: Long): Int {
        if (renderedAt?.let { now - it > IDLE_RESET_MS } != false) reset()
        renderedAt = now
        val frameTop = floor(top - FRAME_PADDING * scale).toInt()
        val frameBottom = ceil(top + (height + FRAME_PADDING) * scale).toInt()
        maxOffset = (-frameTop).coerceAtLeast(0)
        minOffset = -(frameBottom - screenHeight).coerceAtLeast(0)
        val lowest = minOf(minOffset, KEPT_VISIBLE - frameBottom)
        freeRange = lowest..maxOf(maxOffset, screenHeight - KEPT_VISIBLE - frameTop, lowest)
        offset = offset.coerceIn(range())
        return offset
    }

    fun scroll(amount: Double, now: Long, anywhere: Boolean = false): Boolean {
        if (amount == 0.0 || renderedAt?.let { now - it > IDLE_RESET_MS } != false || !anywhere && minOffset == maxOffset) return false
        free = anywhere
        offset = (offset + amount.sign.toInt() * STEP).coerceIn(range())
        return true
    }

    private fun range(): IntRange = if (free) freeRange else minOffset..maxOffset

    private companion object {
        const val STEP = 12
        const val FRAME_PADDING = 4
        const val KEPT_VISIBLE = 24
        const val IDLE_RESET_MS = 250L
    }
}

internal enum class PageDirection { FORWARD, BACKWARD }

internal object PageButtons {
    private val forward = setOf("Next Page", "Next Page →", "Scroll Up", "Scroll Right", "Levels 26 - 50")
    private val backward = setOf("Previous Page", "← Previous Page", "Scroll Down", "Scroll Left", "Levels 1 - 25")
    private val playerChestTitles = setOf("Chest", "Large Chest")

    fun direction(vertical: Double, inverted: Boolean): PageDirection? = when {
        vertical == 0.0 -> null
        (vertical > 0.0) != inverted -> PageDirection.FORWARD
        else -> PageDirection.BACKWARD
    }

    fun isPagedMenu(title: String): Boolean = title !in playerChestTitles

    fun matches(name: String, direction: PageDirection): Boolean = when (direction) {
        PageDirection.FORWARD -> name in forward
        PageDirection.BACKWARD -> name in backward
    }
}

internal class PageScrollGate {
    private var clickedContainer: Int? = null
    private var clickedAt = 0L

    fun claim(containerId: Int, now: Long): Boolean {
        if (containerId == clickedContainer && now - clickedAt < SAME_MENU_RETRY_MS) return false
        clickedContainer = containerId
        clickedAt = now
        return true
    }

    private companion object {
        const val SAME_MENU_RETRY_MS = 1_000L
    }
}

internal object HotbarScroll {
    fun withoutWrap(amount: Double, selected: Int, size: Int): Int =
        (selected - amount.sign.toInt()).coerceIn(0, size - 1)
}
