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
            if (!value) {
                anchor = caret
                scroll = 0f
            }
            val client: Minecraft? = Minecraft.getInstance()
            client?.onTextInputFocusChange(this, value)
        }
    private var caret = initial.length
    private var anchor = caret
    private var scroll = 0f
    private val selectionStart get() = minOf(anchor, caret)
    private val selectionEnd get() = maxOf(anchor, caret)
    private val hasSelection get() = anchor != caret

    override fun isFocused() = active
    override fun setFocused(focused: Boolean) { active = focused }

    fun replace(text: String) {
        value = text
        move(value.length)
        scroll = 0f
    }

    fun selectAll() {
        active = true
        anchor = 0
        caret = value.length
    }

    fun focus(x: Float, content: UiRect, mono: Boolean = false, size: Float = UiTheme.bodySize) {
        val at = x - content.x + scroll
        active = true
        var lower = 0
        var upper = value.codePointCount(0, value.length)
        while (lower < upper) {
            val middle = lower + (upper - lower) / 2
            val start = value.offsetByCodePoints(0, middle)
            val end = value.offsetByCodePoints(start, 1)
            val left = SkijaFonts.measureEditWidth(value.substring(0, start), size, mono)
            val right = SkijaFonts.measureEditWidth(value.substring(0, end), size, mono)
            if (at < (left + right) / 2) upper = middle else lower = middle + 1
        }
        move(value.offsetByCodePoints(0, lower))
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
        background: Boolean = true,
    ) {
        if (background) {
            if (quiet && !active && !draw.hovered(box)) draw.outlined(box, UiTheme.input, UiTheme.divider) else draw.field(box, active)
        }
        draw.clipped(box) {
            if (icon) draw.search(box.x + 13, box.cy, if (active) UiTheme.text else UiTheme.secondary)
            if (prefix.isNotEmpty()) {
                val prefixX = box.x + if (icon) 28f else 9f
                draw.text(prefix, prefixX, box.cy, UiTheme.muted, size, mono = mono)
            }
        }
        val content = content(box, icon, prefix, mono, size)
        val advance = if (active) SkijaFonts.measureEditWidth(value.substring(0, caret), size, mono) else 0f
        val total = if (active) SkijaFonts.measureEditWidth(value, size, mono) else 0f
        val visible = (content.w - 1).coerceAtLeast(0f)
        scroll = if (active) scroll.coerceIn(max(0f, advance - visible), advance)
            .coerceAtMost((total - visible).coerceAtLeast(0f)) else 0f
        val caretX = content.x + advance - scroll
        if (active && content.w > 0 && draw.visible(content)) {
            draw.textInputArea(caretX, box)
        }
        draw.clipped(content) {
            if (active && hasSelection) {
                val start = SkijaFonts.measureEditWidth(value.substring(0, selectionStart), size, mono)
                val end = SkijaFonts.measureEditWidth(value.substring(0, selectionEnd), size, mono)
                draw.fill(UiRect(content.x + start - scroll, content.y + 3, end - start, (content.h - 6).coerceAtLeast(0f)), UiTheme.pressed, 3f)
            }
            if (value.isEmpty()) {
                draw.text(placeholder, content.x, content.cy, UiTheme.muted, size, maxWidth = content.w, mono = mono)
            } else if (active) {
                draw.editText(value, content.x - scroll, content.cy, size, mono, total)
            } else {
                draw.text(value, content.x, content.cy, size = size, maxWidth = content.w, mono = mono)
            }
            if (active && nowMs() / 500 % 2 == 0L) {
                draw.line(caretX, content.cy - 6, caretX, content.cy + 6, UiTheme.text)
            }
        }
    }

    fun key(event: KeyEvent): Boolean {
        if (!active) return false
        when {
            event.isPaste -> Minecraft.getInstance().keyboardHandler.clipboard.takeIf(String::isNotEmpty)?.let(::insert)
            event.isSelectAll -> selectAll()
            event.isCopy -> if (hasSelection) copySelection()
            event.isCut -> if (hasSelection) {
                copySelection()
                delete(selectionStart, selectionEnd)
            }
            else -> when (event.key()) {
                InputConstants.KEY_LEFT -> move(
                    if (!event.hasShiftDown() && hasSelection) selectionStart else previous(),
                    event.hasShiftDown(),
                )
                InputConstants.KEY_RIGHT -> move(
                    if (!event.hasShiftDown() && hasSelection) selectionEnd else next(),
                    event.hasShiftDown(),
                )
                InputConstants.KEY_HOME -> move(0, event.hasShiftDown())
                InputConstants.KEY_END -> move(value.length, event.hasShiftDown())
                InputConstants.KEY_BACKSPACE -> delete(if (hasSelection) selectionStart else previous(), selectionEnd)
                InputConstants.KEY_DELETE -> delete(selectionStart, if (hasSelection) selectionEnd else next())
                else -> return false
            }
        }
        return true
    }

    fun type(event: CharacterEvent): Boolean = active && insert(event.codepointAsString())

    private fun previous() = if (caret == 0) caret else value.offsetByCodePoints(caret, -1)
    private fun next() = if (caret == value.length) caret else value.offsetByCodePoints(caret, 1)

    private fun move(at: Int, extend: Boolean = false) {
        caret = at
        if (!extend) anchor = caret
    }

    private fun copySelection() {
        Minecraft.getInstance().keyboardHandler.clipboard = value.substring(selectionStart, selectionEnd)
    }

    private fun delete(start: Int, end: Int) {
        value = value.removeRange(start, end)
        move(start)
    }

    private fun insert(text: String): Boolean {
        val clean = StringUtil.filterText(text)
        if (text.isNotEmpty() && clean.isEmpty()) return false
        val start = selectionStart
        value = value.replaceRange(start, selectionEnd, clean)
        move(start + clean.length)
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
        if (!viewport.contains(x, y) || !amount.isFinite() || amount == 0.0) return false
        val next = (target - amount.toFloat() * 32).coerceIn(0f, limit)
        if (next == target) return false
        target = next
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
        limit = 0f
        scrollbar = null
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
