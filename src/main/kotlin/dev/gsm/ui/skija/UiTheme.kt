package dev.gsm.ui.skija

import kotlin.math.pow

object UiTheme {
    val frame = 0xFF0F1012.toInt()
    val panel = 0xFF141518.toInt()
    val raised = 0xFF1A1C20.toInt()
    val popup = 0xFF1E2025.toInt()
    val input = 0xFF0C0D0F.toInt()
    val hover = 0xFF22242A.toInt()
    val pressed = 0xFF2B2E35.toInt()
    val selected = 0xFF25282E.toInt()
    val text = 0xFFECEDEF.toInt()
    val secondary = 0xFFB3B7BE.toInt()
    val muted = 0xFF7D828B.toInt()
    val divider = 0xFF22242A.toInt()
    val outline = 0xFF2E3138.toInt()
    val edge = 0xFF4B505A.toInt()
    const val DEFAULT_ACCENT = 0xFF4A8CF7.toInt()
    private const val DARK_INK = 0xFF0C1016.toInt()
    private const val READABLE_LUMINANCE = .26
    private const val READABLE_STEP = .02f
    var accent = DEFAULT_ACCENT
        set(value) {
            field = value or 0xFF000000.toInt()
        }
    val onAccent get() = inkOn(accent)
    val error = 0xFFF2938C.toInt()
    val scrim = 0x80090A0C.toInt()

    fun inkOn(argb: Int): Int {
        val luminance = ((argb shr 16 and 0xFF) * 299 + (argb shr 8 and 0xFF) * 587 + (argb and 0xFF) * 114) / 1000
        return if (luminance >= 140) DARK_INK else text
    }

    fun readable(argb: Int): Int {
        var color = argb
        var lift = 0f
        while (relativeLuminance(color) < READABLE_LUMINANCE) {
            lift += READABLE_STEP
            color = blend(argb, argb or 0xFFFFFF, lift)
        }
        return color
    }

    private fun relativeLuminance(argb: Int): Double {
        fun linear(shift: Int): Double {
            val channel = (argb shr shift and 0xFF) / 255.0
            return if (channel <= .04045) channel / 12.92 else ((channel + .055) / 1.055).pow(2.4)
        }
        return .2126 * linear(16) + .7152 * linear(8) + .0722 * linear(0)
    }

    fun accent(alpha: Int): Int = accent and 0x00FFFFFF or (alpha shl 24)

    fun blend(from: Int, to: Int, amount: Float): Int {
        val t = amount.coerceIn(0f, 1f)
        fun channel(shift: Int) = ((from ushr shift and 0xFF) + ((to ushr shift and 0xFF) - (from ushr shift and 0xFF)) * t).toInt()
        return (channel(24) shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    const val frameRadius = 14f
    const val panelRadius = 10f
    const val cardRadius = 8f
    const val controlRadius = 6f
    const val markRadius = 4f
    const val bodySize = 13f
    const val smallSize = 12f
    const val titleSize = 20f
    const val modalTitleSize = 16f
    const val toggleWidth = 34f
    const val toggleHeight = 18f
    const val controlHeight = 28f
}
