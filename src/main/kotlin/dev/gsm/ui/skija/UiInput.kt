package dev.gsm.ui.skija

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.events.GuiEventListener
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.util.StringUtil
import kotlin.math.max

internal class UiTextInput(initial: String = "") : GuiEventListener {
    var value = initial
        private set
    var active = false
        set(value) {
            if (field == value) return
            field = value
            Minecraft.getInstance().onTextInputFocusChange(this, value)
        }
    private var caret = initial.length
    private var selectAll = false
    private var scroll = 0f

    override fun isFocused() = active
    override fun setFocused(focused: Boolean) { active = focused }

    fun replace(text: String) {
        value = text
        caret = value.length
        selectAll = false
        scroll = 0f
    }

    fun focus(x: Float, content: UiRect, mono: Boolean = false, size: Float = UiTheme.bodySize) {
        val at = x - content.x + scroll
        active = true
        selectAll = false
        var lower = 0
        var upper = value.codePointCount(0, value.length)
        while (lower < upper) {
            val middle = lower + (upper - lower) / 2
            val start = value.offsetByCodePoints(0, middle)
            val end = value.offsetByCodePoints(start, 1)
            val left = SkijaFonts.measureWidth(value.substring(0, start), size, mono)
            val right = SkijaFonts.measureWidth(value.substring(0, end), size, mono)
            if (at < (left + right) / 2) upper = middle else lower = middle + 1
        }
        caret = value.offsetByCodePoints(0, lower)
    }

    fun draw(
        draw: UiDraw,
        box: UiRect,
        placeholder: String = "",
        icon: Boolean = false,
        mono: Boolean = false,
        prefix: String = "",
        size: Float = UiTheme.bodySize,
        quiet: Boolean = false,
    ) {
        if (quiet && !active && !draw.hovered(box)) {
            draw.fill(box, UiTheme.input, UiTheme.controlRadius)
            draw.border(box, UiTheme.divider)
        } else {
            draw.field(box, active)
        }
        if (icon) draw.search(box.x + 13, box.cy, if (active) UiTheme.text else UiTheme.secondary)
        if (prefix.isNotEmpty()) {
            val prefixX = box.x + if (icon) 28f else 9f
            draw.text(prefix, prefixX, box.cy, UiTheme.muted, size, mono = mono)
        }
        val content = content(box, icon, prefix, mono, size)
        val advance = SkijaFonts.measureWidth(value.substring(0, caret), size, mono)
        val total = SkijaFonts.measureWidth(value, size, mono)
        val visible = (content.w - 1).coerceAtLeast(0f)
        scroll = if (active) scroll.coerceIn(max(0f, advance - visible), advance)
            .coerceAtMost((total - visible).coerceAtLeast(0f)) else 0f
        val caretX = content.x + advance - scroll
        if (active) {
            val x = caretX.toInt()
            Minecraft.getInstance().textInputManager().setTextInputArea(x, box.y.toInt(), x + 1, box.bottom.toInt())
        }
        draw.clipped(content) {
            if (active && selectAll) {
                draw.fill(UiRect(content.x, content.y + 3, total, (content.h - 6).coerceAtLeast(0f)), UiTheme.pressed, 3f)
            }
            if (value.isEmpty()) {
                draw.text(placeholder, content.x, content.cy, UiTheme.muted, size, maxWidth = content.w, mono = mono)
            } else {
                val maxWidth = if (active) Float.POSITIVE_INFINITY else content.w
                draw.text(value, content.x - scroll, content.cy, size = size, maxWidth = maxWidth, mono = mono)
            }
            if (active && !selectAll && nowMs() / 500 % 2 == 0L) {
                draw.line(caretX, content.cy - 6, caretX, content.cy + 6, UiTheme.text)
            }
        }
    }

    fun key(event: KeyEvent): Boolean {
        if (!active) return false
        when {
            event.isPaste -> insert(Minecraft.getInstance().keyboardHandler.clipboard)
            event.isSelectAll -> selectAll = true
            event.isCopy -> if (selectAll) Minecraft.getInstance().keyboardHandler.clipboard = value
            event.isCut -> if (selectAll) {
                Minecraft.getInstance().keyboardHandler.clipboard = value
                insert("")
            }
            else -> when (event.key()) {
                InputConstants.KEY_LEFT -> move(if (selectAll) 0 else previous())
                InputConstants.KEY_RIGHT -> move(if (selectAll) value.length else next())
                InputConstants.KEY_HOME -> move(0)
                InputConstants.KEY_END -> move(value.length)
                InputConstants.KEY_BACKSPACE -> if (selectAll) insert("") else delete(previous(), caret)
                InputConstants.KEY_DELETE -> if (selectAll) insert("") else delete(caret, next())
                else -> return false
            }
        }
        return true
    }

    fun type(event: CharacterEvent): Boolean = active && insert(event.codepointAsString())

    private fun previous() = if (caret == 0) caret else value.offsetByCodePoints(caret, -1)
    private fun next() = if (caret == value.length) caret else value.offsetByCodePoints(caret, 1)

    private fun move(at: Int) {
        caret = at
        selectAll = false
    }

    private fun delete(start: Int, end: Int) {
        value = value.removeRange(start, end)
        move(start)
    }

    private fun insert(text: String): Boolean {
        val clean = StringUtil.filterText(text)
        if (text.isNotEmpty() && clean.isEmpty()) return false
        if (selectAll) replace(clean) else {
            value = value.substring(0, caret) + clean + value.substring(caret)
            caret += clean.length
        }
        return true
    }

    companion object {
        fun content(
            box: UiRect,
            icon: Boolean = false,
            prefix: String = "",
            mono: Boolean = false,
            size: Float = UiTheme.bodySize,
        ): UiRect {
            val base = if (icon) 28f else if (prefix.isNotEmpty()) 9f else 10f
            val start = base + if (prefix.isNotEmpty()) SkijaFonts.measureWidth(prefix, size, mono) + 1f else 0f
            return UiRect(box.x + start, box.y, (box.w - start - 10).coerceAtLeast(0f), box.h)
        }
    }
}

internal data class ScrollbarThumbLayout(val track: UiRect, val thumb: UiRect, val scrollLimit: Float) {
    val travel get() = track.h - thumb.h
}

internal class UiScroll {
    var offset = 0f
        private set
    private var target = 0f
    private var limit = 0f
    private var scrollbar: ScrollbarThumbLayout? = null
    private var grab: Float? = null
    private var viewport = UiRect(0f, 0f, 0f, 0f)

    fun layout(box: UiRect, contentHeight: Float, seconds: Float, trackInset: Float = 0f): Float {
        viewport = box
        limit = (contentHeight - box.h).coerceAtLeast(0f)
        target = target.coerceIn(0f, limit)
        offset = UiAnim.approach(offset.coerceIn(0f, limit), target, seconds)
        scrollbar = thumbLayout(box, contentHeight, offset, trackInset)
        if (scrollbar == null) grab = null
        return offset
    }

    fun draw(draw: UiDraw) {
        scrollbar?.thumb?.let { draw.fill(it, if (grab != null || draw.hovered(it)) UiTheme.edge else UiTheme.outline, 2f) }
    }

    fun wheel(x: Float, y: Float, amount: Double): Boolean {
        if (!viewport.contains(x, y) || limit == 0f) return false
        target = (target - amount.toFloat() * 32).coerceIn(0f, limit)
        return true
    }

    fun click(x: Float, y: Float): Boolean {
        val layout = scrollbar ?: return false
        val hit = UiRect(viewport.right - HIT_WIDTH, layout.track.y, HIT_WIDTH, layout.track.h)
        if (!viewport.contains(x, y) || !hit.contains(x, y)) return false
        val bar = layout.thumb
        grab = if (y >= bar.y && y < bar.bottom) y - bar.y else bar.h / 2
        drag(y)
        return true
    }

    fun drag(y: Float): Boolean {
        val start = grab ?: return false
        val layout = scrollbar ?: return false
        if (layout.travel > 0f) {
            target = ((y - layout.track.y - start) / layout.travel).coerceIn(0f, 1f) * layout.scrollLimit
            offset = target
            scrollbar = layout.copy(thumb = layout.thumb.copy(y = layout.track.y + layout.travel * offset / layout.scrollLimit))
        }
        return true
    }

    fun release(): Boolean {
        val dragging = grab != null
        grab = null
        return dragging
    }

    fun reveal(top: Float, bottom: Float) {
        target = revealOffset(target, viewport.h, top, bottom).coerceIn(0f, limit)
    }

    fun reset() {
        offset = 0f
        target = 0f
        grab = null
    }

    companion object {
        const val THUMB_WIDTH = 4f
        const val RIGHT_INSET = 2f
        const val HIT_WIDTH = 8f
        const val CONTENT_GUTTER = 12f
        private const val MIN_THUMB_HEIGHT = 14f
        private const val MIN_DRAG_TRAVEL = 2f

        fun thumbLayout(
            viewport: UiRect,
            contentHeight: Float,
            offset: Float,
            trackInset: Float = 0f,
            thumbWidth: Float = THUMB_WIDTH,
            rightInset: Float = RIGHT_INSET,
            minThumbHeight: Float = MIN_THUMB_HEIGHT,
        ): ScrollbarThumbLayout? {
            val scrollLimit = contentHeight - viewport.h
            if (scrollLimit <= 0f || viewport.h <= 0f) return null
            val inset = trackInset.coerceIn(0f, viewport.h / 2)
            val track = UiRect(viewport.right - rightInset - thumbWidth, viewport.y + inset, thumbWidth, viewport.h - inset * 2)
            if (track.h <= 0f) return null
            val maxHeight = track.h - minOf(MIN_DRAG_TRAVEL, track.h / 2)
            val minHeight = minThumbHeight.coerceIn(0f, maxHeight)
            val height = (track.h * (viewport.h / contentHeight)).coerceIn(minHeight, maxHeight)
            val y = track.y + (track.h - height) * offset.coerceIn(0f, scrollLimit) / scrollLimit
            return ScrollbarThumbLayout(track, UiRect(track.x, y, thumbWidth, height), scrollLimit)
        }
    }
}

internal fun revealOffset(offset: Float, viewportHeight: Float, top: Float, bottom: Float): Float = when {
    top < offset -> top
    bottom > offset + viewportHeight -> bottom - viewportHeight
    else -> offset
}
