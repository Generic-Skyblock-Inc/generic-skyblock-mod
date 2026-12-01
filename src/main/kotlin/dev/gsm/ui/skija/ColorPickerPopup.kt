package dev.gsm.ui.skija

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.config.ColorSetting
import dev.gsm.core.config.Setting
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.util.ARGB
import java.awt.Color
import java.util.Locale
import kotlin.math.roundToInt

internal class ColorPickerPopup(private val setting: Setting<Int>, private val save: () -> Unit) {
    private data class Controls(val saturationValue: UiRect, val hue: UiRect, val alpha: UiRect?, val hex: UiRect)

    private val hasAlpha = (setting as? ColorSetting)?.alpha ?: true
    private val opened = System.nanoTime()

    private val hsv = FloatArray(3)
    private var alpha = 0f
    private val hexInput = UiTextInput(hex(setting.value, hasAlpha))
    private var controls: Controls? = null

    val editingHex get() = hexInput.active
    val color get() = setting.value

    init {
        restoreColor(setting.value)
    }

    fun draw(draw: UiDraw, anchor: UiRect, screen: UiRect): UiRect {
        val width = minOf(WIDTH, (screen.w - 12).coerceAtLeast(0f))
        val alphaRow = if (hasAlpha) BAR + GAP else 0f
        val height = PADDING * 2 + SV_HEIGHT + alphaRow + GAP + HEX_HEIGHT
        val box = popupBounds(anchor, screen, width, height)
        if (box.w <= BAR + GAP + PADDING * 2 || box.h <= 0) {
            controls = null
            return box
        }
        val sv = UiRect(box.x + PADDING, box.y + PADDING, box.w - PADDING * 2 - GAP - BAR, SV_HEIGHT)
        val hueBar = UiRect(sv.right + GAP, sv.y, BAR, sv.h)
        val alphaBar = if (hasAlpha) UiRect(sv.x, sv.bottom + GAP, hueBar.right - sv.x, BAR) else null
        val hexBox = UiRect(sv.x, (alphaBar ?: sv).bottom + GAP, hueBar.right - sv.x, HEX_HEIGHT)
        controls = Controls(sv, hueBar, alphaBar, hexBox)

        draw.faded(screen, UiAnim.appear(opened)) {
            draw.shadow(box)
            draw.panel(box)
            val hueColor = Color.HSBtoRGB(hsv[0], 1f, 1f)
            draw.gradient(sv, intArrayOf(-1, hueColor), radius = UiTheme.controlRadius)
            draw.gradient(sv, intArrayOf(0, 0xFF000000.toInt()), vertical = true, radius = UiTheme.controlRadius)
            draw.gradient(hueBar, hueColors, vertical = true, radius = BAR / 2)
            if (alphaBar != null) {
                draw.clipped(alphaBar, BAR / 2) { draw.checker(alphaBar) }
                draw.gradient(alphaBar, intArrayOf(ARGB.transparent(setting.value), ARGB.opaque(setting.value)), radius = BAR / 2)
            }

            val opaque = ARGB.opaque(setting.value)
            draw.handle(sv.x + sv.w * hsv[1], sv.y + sv.h * (1 - hsv[2]), HANDLE, opaque)
            draw.handle(hueBar.cx, slide(hueBar.y, hueBar.h, hsv[0]), HANDLE, hueColor)
            if (alphaBar != null) draw.handle(slide(alphaBar.x, alphaBar.w, alpha), alphaBar.cy, HANDLE, setting.value)

            draw.field(hexBox, hexInput.active)
            draw.swatch(UiRect(hexBox.x + 8, hexBox.cy - 7, 14f, 14f), if (hasAlpha) setting.value else opaque, 7f)
            val field = UiRect(hexBox.x + HEX_TEXT_INSET, hexBox.y, hexBox.w - HEX_TEXT_INSET, hexBox.h)
            hexInput.draw(draw, field, mono = true, size = UiTheme.smallSize, background = false)
        }
        return box
    }

    private fun slide(start: Float, length: Float, position: Float) =
        (start + length * position).coerceIn(start + HANDLE - 1, start + length - HANDLE + 1)

    fun click(x: Float, y: Float, beginDrag: ((Float, Float) -> Unit) -> Unit) {
        val (sv, hueBar, alphaBar, hexBox) = controls ?: return
        fun startDrag(area: UiRect, update: (Float, Float) -> Int) {
            commitHex()
            beginDrag { px, py ->
                val horizontal = ((px - area.x) / area.w).coerceIn(0f, 1f)
                val vertical = ((py - area.y) / area.h).coerceIn(0f, 1f)
                setting.value = update(horizontal, vertical)
                hexInput.replace(hex(setting.value, hasAlpha))
            }
        }

        when {
            hexBox.contains(x, y) -> {
                val field = UiRect(hexBox.x + HEX_TEXT_INSET, hexBox.y, hexBox.w - HEX_TEXT_INSET, hexBox.h)
                hexInput.focus(x, UiTextInput.content(field, mono = true, size = UiTheme.smallSize), mono = true, size = UiTheme.smallSize)
            }
            alphaBar?.contains(x, y) == true -> startDrag(alphaBar) { amount, _ ->
                alpha = amount
                ARGB.color((alpha * 255).roundToInt(), setting.value)
            }
            hueBar.contains(x, y) -> startDrag(hueBar) { _, hue ->
                hsv[0] = hue.coerceAtMost(.9999f)
                hsvColor()
            }
            sv.contains(x, y) -> startDrag(sv) { saturation, vertical ->
                hsv[1] = saturation
                hsv[2] = 1 - vertical
                hsvColor()
            }
            else -> commitHex()
        }
    }

    fun key(event: KeyEvent): Boolean {
        if (event.isEscape) {
            hexInput.replace(hex(setting.value, hasAlpha))
            hexInput.active = false
            return true
        }
        if (event.isConfirmation || event.key() == InputConstants.KEY_TAB) {
            commitHex()
            return true
        }
        return hexInput.key(event)
    }

    fun type(event: CharacterEvent): Boolean = hexInput.type(event)

    fun dismiss() {
        commitHex()
        controls = null
    }

    private fun commitHex() {
        if (!hexInput.active) return
        hexInput.active = false
        val digits = hexInput.value.trim().removePrefix("#")
        val parsed = digits.toUIntOrNull(16)?.toInt()
        val color = when (digits.length) {
            6 -> parsed?.let { ARGB.color(ARGB.alpha(setting.value), it) }
            8 -> parsed?.let { if (hasAlpha) it else ARGB.color(ARGB.alpha(setting.value), it) }
            else -> null
        }
        if (color != null && setting.value != color) {
            restoreColor(color)
            setting.value = color
            save()
        }
        hexInput.replace(hex(setting.value, hasAlpha))
    }

    private fun hsvColor() = ARGB.color((alpha * 255).roundToInt(), Color.HSBtoRGB(hsv[0], hsv[1], hsv[2]))

    private fun restoreColor(argb: Int) {
        Color.RGBtoHSB(ARGB.red(argb), ARGB.green(argb), ARGB.blue(argb), hsv)
        alpha = ARGB.alpha(argb) / 255f
    }

    companion object {
        private val hueColors = IntArray(7) { Color.HSBtoRGB(it / 6f, 1f, 1f) }
        private const val WIDTH = 216f
        private const val PADDING = 12f
        private const val GAP = 10f
        private const val BAR = 12f
        private const val SV_HEIGHT = 128f
        private const val HEX_HEIGHT = 28f
        private const val HEX_TEXT_INSET = 22f
        private const val HANDLE = 7f

        fun hex(argb: Int, alpha: Boolean = true): String =
            if (alpha) "#%08x".format(Locale.ROOT, argb) else "#%06x".format(Locale.ROOT, argb and 0xFFFFFF)
    }
}
