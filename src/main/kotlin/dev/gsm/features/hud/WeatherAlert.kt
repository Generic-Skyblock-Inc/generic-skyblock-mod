package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.sounds.SoundEvents
import java.util.Locale

@GsmFeature
internal object WeatherAlert : Feature("weather_alert", "Weather Alert", "weather timer and start alerts", Category.HUD) {
    private val showHud = toggle("show_hud", "Weather HUD", true)
    private val display = hud("hud", "Weather Timer", HudBounds(x = 8f, y = 146f), listOf("thunder: ends in 2:30"), toggle = showHud)
    private val alertStart = toggle("alert_start", "Alert When It Starts", true)
    private val alertSoon = toggle("alert_soon", "Alert 30s Before It Starts")
    private val events = multiSelect("events", "Alert For", WeatherParser.events, WeatherParser.events.toSet(),
        visibleWhen = { alertStart.value || alertSoon.value })
    private val watch = WeatherWatch()

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            val status = WeatherParser.parse(event.lines)
            for (alert in watch.observe(status, nowMs())) {
                if (alert.event !in events.value) continue
                when (alert) {
                    is WeatherAlertKind.Started -> if (alertStart.value) announce("${alert.event.lowercase(Locale.ROOT)} started")
                    is WeatherAlertKind.StartingSoon -> if (alertSoon.value) announce("${alert.event.lowercase(Locale.ROOT)} soon")
                }
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { watch.reset() }
        HudManager.registerLineHud(this, display, preview = { listOf(weatherLine("thunder", true, "2:30")) }) {
            if (!GsmMod.skyBlock.inSkyBlock) return@registerLineHud emptyList()
            val now = nowMs()
            val status = watch.current ?: return@registerLineHud emptyList()
            val remaining = watch.remainingMs(now) ?: return@registerLineHud emptyList()
            listOf(weatherLine(status.event.lowercase(Locale.ROOT), status.active, EffectTabParser.formatClock(remaining)))
        }
    }

    private fun weatherLine(event: String, active: Boolean, remaining: String): HudLine {
        val phase = if (active) HudSpan("ends in ", HudText.GOOD) else HudSpan("starts in ", HudText.WARN)
        return HudLine(listOf(HudSpan("$event: ", HudText.LABEL), phase, HudSpan(remaining, HudText.AQUA)))
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.inSkyBlock) {
            watch.observe(WeatherParser.parse(GsmMod.skyBlock.tabLines), nowMs())
        }
    }

    override fun onDisable() = watch.reset()

    private fun announce(title: String) {
        val island = GsmMod.skyBlock.island.displayName.lowercase(Locale.ROOT)
        PopupManager.banner(title, island, sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "weather_alert")
    }
}

internal data class WeatherStatus(val event: String, val active: Boolean, val remainingSeconds: Int)

internal sealed interface WeatherAlertKind {
    val event: String

    data class Started(override val event: String) : WeatherAlertKind
    data class StartingSoon(override val event: String) : WeatherAlertKind
}

internal object WeatherParser {
    val events = listOf(
        "Acid Rain", "Ashfall", "Blizzard", "Blooming", "Blossoming", "Breeze", "Hellstorm", "Mist", "Moonfall",
        "Rain", "Rockfall", "Smog", "Snowstorm", "Thunder", "Thunderstorm", "Tropical Rain", "Voidstorm", "Wispfall",
    )
    private val line = Regex("""^(${events.sortedByDescending(String::length).joinToString("|") { Regex.escape(it) }}):\s+(.+)$""")
    private val timer = Regex("""^(?:(in|for)\s+)?(?:(\d+)h\s*)?(?:(\d+)m\s*)?(?:(\d+)s)?(\s+left)?""")

    fun parse(tabLines: List<String>): WeatherStatus? = tabLines.firstNotNullOfOrNull { raw ->
        val match = line.matchEntire(stripFormatting(raw).trim()) ?: return@firstNotNullOfOrNull null
        status(match.groupValues[1], match.groupValues[2].trim())
    }

    private fun status(event: String, value: String): WeatherStatus? {
        val match = timer.find(value) ?: return null
        val (prefix, hours, minutes, seconds) = match.destructured
        if (hours.isEmpty() && minutes.isEmpty() && seconds.isEmpty()) return null
        val total = (hours.toIntOrNull() ?: 0) * 3600 + (minutes.toIntOrNull() ?: 0) * 60 + (seconds.toIntOrNull() ?: 0)
        return WeatherStatus(event, active = prefix != "in", remainingSeconds = total)
    }
}

internal class WeatherWatch {
    var current: WeatherStatus? = null
        private set
    private var observedAt = 0L
    private var primed = false
    private var warnedSoon: String? = null

    fun observe(status: WeatherStatus?, now: Long): List<WeatherAlertKind> {
        val previous = current
        current = status
        observedAt = now
        if (status == null) {
            warnedSoon = null
            return emptyList()
        }
        if (!primed) {
            primed = true
            if (!status.active && status.remainingSeconds <= SOON_SECONDS) warnedSoon = status.event
            return emptyList()
        }
        if (status.active) {
            warnedSoon = null
            val started = previous == null || !previous.active || previous.event != status.event
            return if (started) listOf(WeatherAlertKind.Started(status.event)) else emptyList()
        }
        if (status.remainingSeconds <= SOON_SECONDS && warnedSoon != status.event) {
            warnedSoon = status.event
            return listOf(WeatherAlertKind.StartingSoon(status.event))
        }
        return emptyList()
    }

    fun remainingMs(now: Long): Long? {
        val status = current ?: return null
        return (status.remainingSeconds * 1000L - (now - observedAt)).takeIf { it > 0 }
    }

    fun reset() {
        current = null
        observedAt = 0L
        primed = false
        warnedSoon = null
    }

    private companion object {
        const val SOON_SECONDS = 30
    }
}
