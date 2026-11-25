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

    init {
        restoreColor(setting.value)
    }

    fun draw(draw: UiDraw, anchor: UiRect, screen: UiRect): UiRect {
        val side = minOf(112f, (screen.w - 28).coerceAtLeast(1f), (screen.h - 87).coerceAtLeast(1f))
        val box = popupBounds(anchor, screen, side + 16, side + 75)
        draw.shadow(box)
        draw.panel(box)

        val sv = UiRect(box.x + 8, box.y + 8, side, side)
        val hueBar = UiRect(sv.x, sv.bottom + 7, side, 9f)
        val alphaBar = UiRect(sv.x, hueBar.bottom + 7, side, 9f)
        val hexBox = UiRect(sv.x, alphaBar.bottom + 7, side, 20f)
        controls = Controls(sv, hueBar, alphaBar, hexBox)

        val hueColor = Color.HSBtoRGB(hsv[0], 1f, 1f)
        draw.gradient(sv, intArrayOf(-1, hueColor))
        draw.gradient(sv, intArrayOf(0, 0xFF000000.toInt()), vertical = true)
        val pointerX = sv.x + sv.w * hsv[1]
        val pointerY = sv.y + sv.h * (1 - hsv[2])
        draw.circle(pointerX, pointerY, 5f, UiTheme.frame)
        draw.circle(pointerX, pointerY, 3.5f, UiTheme.text)

        draw.gradient(hueBar, hueColors)
        draw.swatch(alphaBar, 0)
        draw.gradient(alphaBar, intArrayOf(ARGB.transparent(setting.value), ARGB.opaque(setting.value)))
        for ((bar, position) in listOf(hueBar to hsv[0], alphaBar to alpha)) {
            val mark = bar.x + bar.w * position
            draw.circle(mark, bar.cy, 6f, UiTheme.frame)
            draw.circle(mark, bar.cy, 4.5f, UiTheme.text)
        }
        hexInput.draw(draw, hexBox, mono = true)
        return box
    }

    fun click(x: Float, y: Float, beginDrag: ((Float, Float) -> Unit) -> Unit) {
        val (sv, hueBar, alphaBar, hexBox) = controls ?: return
        fun startDrag(area: UiRect, update: (Float, Float) -> Unit) {
            commitHex()
            beginDrag { px, py ->
                val horizontal = ((px - area.x) / area.w).coerceIn(0f, 1f)
                val vertical = ((py - area.y) / area.h).coerceIn(0f, 1f)
                update(horizontal, vertical)
                val rgb = Color.HSBtoRGB(hsv[0], hsv[1], hsv[2])
                setting.value = ARGB.color((alpha * 255).roundToInt(), rgb)
                hexInput.replace(hex(setting.value))
            }
        }

        when {
            hexBox.contains(x, y) -> hexInput.focus(x, UiTextInput.content(hexBox), mono = true)
            alphaBar.contains(x, y) -> startDrag(alphaBar) { amount, _ -> alpha = amount }
            hueBar.contains(x, y) -> startDrag(hueBar) { hue, _ -> hsv[0] = hue }
            sv.contains(x, y) -> startDrag(sv) { saturation, vertical ->
                hsv[1] = saturation
                hsv[2] = 1 - vertical
            }
        }
    }

    fun key(event: KeyEvent): Boolean {
        if (event.isEscape) {
            hexInput.replace(hex(setting.value))
            hexInput.active = false
            return true
        }
        if (event.isConfirmation) {
            commitHex()
            return true
        }
        return hexInput.key(event) || event.key() == InputConstants.KEY_TAB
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
        val color = digits.takeIf { it.length == 8 }?.toUIntOrNull(16)?.toInt()
        if (color != null) {
            restoreColor(color)
            if (setting.value != color) {
                setting.value = color
                save()
            }
        }
        hexInput.replace(hex(setting.value))
    }

    private fun restoreColor(argb: Int) {
        Color.RGBtoHSB(ARGB.red(argb), ARGB.green(argb), ARGB.blue(argb), hsv)
        alpha = ARGB.alpha(argb) / 255f
    }

    companion object {
        private val hueColors = IntArray(7) { Color.HSBtoRGB(it / 6f, 1f, 1f) }

        fun hex(argb: Int): String = "#%08X".format(Locale.ROOT, argb)
    }
}
