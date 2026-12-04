package dev.gsm.features.foraging

import dev.gsm.features.farming.GardenSuiteLogic
import dev.gsm.util.stripFormatting

internal object RainTimerLogic {
    const val ADDED_RAIN_MS = 60_000L
    private val tabRain = Regex("""^\s*(?:Rain|Thunder):\s*(.+?)\s*$""")
    private const val NO_RAIN = "No rain!"
    private const val RAIN_ADDED = "You added a minute of rain!"

    sealed interface TabRain {
        data object None : TabRain
        data class Remaining(val millis: Long) : TabRain
    }

    fun tabRain(lines: List<String>): TabRain? = lines.firstNotNullOfOrNull { line ->
        val value = tabRain.matchEntire(stripFormatting(line))?.groupValues?.get(1) ?: return@firstNotNullOfOrNull null
        if (value == NO_RAIN) TabRain.None else GardenSuiteLogic.duration(value)?.let(TabRain::Remaining)
    }

    fun addedRain(message: String): Boolean = stripFormatting(message).trim().startsWith(RAIN_ADDED)

    class Timer {
        var endsAtMs: Long? = null
            private set

        fun onTab(rain: TabRain, now: Long) {
            endsAtMs = when (rain) {
                TabRain.None -> null
                is TabRain.Remaining -> now + rain.millis
            }
        }

        fun onRainAdded(now: Long) {
            endsAtMs = maxOf(endsAtMs ?: now, now) + ADDED_RAIN_MS
        }

        fun remaining(now: Long): Long? = endsAtMs?.let { it - now }?.takeIf { it > 0 }

        fun clear() {
            endsAtMs = null
        }
    }
}
