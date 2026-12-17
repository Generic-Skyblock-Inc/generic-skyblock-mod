package dev.gsm.features.general

import dev.gsm.util.stripFormatting
import kotlin.math.roundToLong

internal object ClientTweaksLogic {
    const val VANILLA_CAMERA_DISTANCE = 4.0

    fun volumeScale(percent: Double): Float = (percent / 100.0).coerceIn(0.0, 1.0).toFloat()

    fun limitFramerate(currentLimit: Int, windowActive: Boolean, cap: Int): Int {
        if (windowActive) return currentLimit
        val safeCap = cap.coerceAtLeast(1)
        return if (currentLimit <= 0) safeCap else minOf(currentLimit, safeCap)
    }

    fun timeTicks(preset: TimePreset, customTicks: Double): Long =
        preset.fixedTicks ?: customTicks.roundToLong().coerceIn(0L, 23_999L)

    fun cameraDistance(vanilla: Float, distance: Double): Float = (vanilla * distance / VANILLA_CAMERA_DISTANCE).toFloat()

    fun isShortbow(lore: List<String>): Boolean =
        lore.any { stripFormatting(it).trim().startsWith("Shortbow:", ignoreCase = true) }
}

internal enum class TimePreset(val label: String, val fixedTicks: Long?) {
    DAWN("dawn", 0L),
    DAY("day", 1000L),
    NOON("noon", 6000L),
    SUNSET("sunset", 12500L),
    NIGHT("night", 15000L),
    MIDNIGHT("midnight", 18000L),
    CUSTOM("custom", null);

    companion object {
        fun fromLabel(label: String): TimePreset = entries.firstOrNull { it.label == label } ?: NOON
    }
}
