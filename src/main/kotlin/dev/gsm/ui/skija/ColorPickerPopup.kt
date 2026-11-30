package dev.gsm.ui.skija

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.config.Setting
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.util.ARGB
import java.awt.Color
import java.util.Locale
import kotlin.math.roundToInt

internal class ColorPickerPopup(private val setting: Setting<Int>, private val save: () -> Unit) {
    private data class Controls(val saturationValue: UiRect, val hue: UiRect, val alpha: UiRect, val hex: UiRect)

    private val hsv = FloatArray(3)
    private var alpha = 0f
    private val hexInput = UiTextInput(hex(setting.value))
    private var controls: Controls? = null

    val editingHex get() = hexInput.active
    val color get() = setting.value

    init {
        restoreColor(setting.value)
    }

    fun draw(draw: UiDraw, anchor: UiRect, screen: UiRect): UiRect {
        val width = minOf(128f, (screen.w - 12).coerceAtLeast(0f))
        val box = popupBounds(anchor, screen, width, (width - 16).coerceAtLeast(0f) + 75)
        if (box.w <= 0 || box.h <= 0) {
            controls = null
            return box
        }
        draw.shadow(box)
        draw.panel(box)

        val spacing = minOf(1f, box.h / 100)
        val inset = minOf(8f, box.w / 5)
        val gap = 7f * spacing
        val side = box.w - inset * 2
        val sv = UiRect(box.x + inset, box.y + 8 * spacing, side, box.h - 75 * spacing)
        val hueBar = UiRect(sv.x, sv.bottom + gap, side, 9f * spacing)
        val alphaBar = UiRect(sv.x, hueBar.bottom + gap, side, 9f * spacing)
        val hexBox = UiRect(sv.x, alphaBar.bottom + gap, side, 20f * spacing)
        controls = Controls(sv, hueBar, alphaBar, hexBox)

        draw.clipped(box, UiTheme.panelRadius) {
            val hueColor = Color.HSBtoRGB(hsv[0], 1f, 1f)
            draw.gradient(sv, intArrayOf(-1, hueColor))
            draw.gradient(sv, intArrayOf(0, 0xFF000000.toInt()), vertical = true)
            val pointerX = sv.x + sv.w * hsv[1]
            val pointerY = sv.y + sv.h * (1 - hsv[2])
            draw.circle(pointerX, pointerY, 5f * spacing, UiTheme.frame)
            draw.circle(pointerX, pointerY, 3.5f * spacing, UiTheme.text)

            draw.gradient(hueBar, hueColors)
            draw.swatch(alphaBar, 0)
            draw.gradient(alphaBar, intArrayOf(ARGB.transparent(setting.value), ARGB.opaque(setting.value)))
            for ((bar, position) in listOf(hueBar to hsv[0], alphaBar to alpha)) {
                val mark = bar.x + bar.w * position
                draw.circle(mark, bar.cy, 6f * spacing, UiTheme.frame)
                draw.circle(mark, bar.cy, 4.5f * spacing, UiTheme.text)
            }
            hexInput.draw(draw, hexBox, mono = true, size = hexSize(hexBox))
        }
        return box
    }

    fun click(x: Float, y: Float, beginDrag: ((Float, Float) -> Unit) -> Unit) {
        val (sv, hueBar, alphaBar, hexBox) = controls ?: return
        fun startDrag(area: UiRect, update: (Float, Float) -> Int) {
            commitHex()
            beginDrag { px, py ->
                val horizontal = ((px - area.x) / area.w).coerceIn(0f, 1f)
                val vertical = ((py - area.y) / area.h).coerceIn(0f, 1f)
                setting.value = update(horizontal, vertical)
                hexInput.replace(hex(setting.value))
            }
        }

        when {
            hexBox.contains(x, y) -> {
                val size = hexSize(hexBox)
                hexInput.focus(x, UiTextInput.content(hexBox, mono = true, size = size), mono = true, size = size)
            }
            alphaBar.contains(x, y) -> startDrag(alphaBar) { amount, _ ->
                alpha = amount
                ARGB.color((alpha * 255).roundToInt(), setting.value)
            }
            hueBar.contains(x, y) -> startDrag(hueBar) { hue, _ ->
                hsv[0] = hue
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
            hexInput.replace(hex(setting.value))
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
            8 -> parsed
            else -> null
        }
        if (color != null && setting.value != color) {
            restoreColor(color)
            setting.value = color
            save()
        }
        hexInput.replace(hex(setting.value))
    }

    private fun hsvColor() = ARGB.color((alpha * 255).roundToInt(), Color.HSBtoRGB(hsv[0], hsv[1], hsv[2]))

    private fun hexSize(box: UiRect) = minOf(UiTheme.bodySize, box.h * 0.65f)

    private fun restoreColor(argb: Int) {
        Color.RGBtoHSB(ARGB.red(argb), ARGB.green(argb), ARGB.blue(argb), hsv)
        alpha = ARGB.alpha(argb) / 255f
    }

    companion object {
        private val hueColors = IntArray(7) { Color.HSBtoRGB(it / 6f, 1f, 1f) }

        fun hex(argb: Int): String = "#%08x".format(Locale.ROOT, argb)
    }
}
