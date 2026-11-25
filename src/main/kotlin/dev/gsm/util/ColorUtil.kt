package dev.gsm.util

import kotlin.math.roundToInt

object ColorUtil {
    fun withAlpha(color: Int, alpha: Int): Int = rgb(color) or (alpha.coerceIn(0, 255) shl 24)

    fun withAlpha(color: Int, alphaFraction: Float): Int =
        withAlpha(color, (alphaFraction.coerceIn(0f, 1f) * 255).roundToInt())

    fun scaleAlpha(argb: Int, factor: Float): Int =
        withAlpha(argb, (alpha(argb) * factor.coerceIn(0f, 1f)).roundToInt())

    fun rgb(color: Int): Int = color and 0x00FFFFFF

    fun alpha(argb: Int): Int = (argb ushr 24) and 0xFF
}
