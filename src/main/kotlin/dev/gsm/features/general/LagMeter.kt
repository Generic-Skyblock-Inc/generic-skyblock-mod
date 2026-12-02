package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.nowMs
import java.util.Locale

@GsmFeature
internal object LagMeter : Feature("lag_meter", "Lag Meter", "server tps from time updates", Category.GENERAL) {
    private val display = hud("hud", "lag meter", HudBounds(x = -8f, y = -24f, anchor = HudAnchor.BOTTOM_RIGHT),
        listOf("server tps: 19.9"))
    private val stallAfter = slider("stall_ms", "show lag after (ms)", 1500.0, 500.0..10_000.0)
    private val meter = ServerTickMeter()

    init {
        GsmMod.events.subscribe<WorldChangeEvent> { meter.reset() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { meter.reset() }
        HudManager.registerCustomHud(this, display, everyFrame = true) { preview ->
            if (preview) HudContent(listOf(tpsLine(PREVIEW_TPS))) else content(nowMs())
        }
    }

    override fun onDisable() = meter.reset()

    @JvmStatic
    fun onTimePacket(gameTime: Long) {
        if (enabled) meter.record(gameTime, nowMs())
    }

    private fun content(now: Long): HudContent? {
        val lines = buildList {
            meter.tps()?.let { add(tpsLine(it)) }
            val silent = meter.sinceLastUpdate(now)
            if (silent != null && silent >= stallAfter.value) {
                add(HudLine(listOf(
                    HudSpan("no server tick: ", HudText.GRAY),
                    HudSpan(String.format(Locale.ROOT, "%.1fs", silent / 1000.0), HudText.RED),
                )))
            }
        }
        return lines.takeIf { it.isNotEmpty() }?.let(::HudContent)
    }

    private fun tpsLine(tps: Double) = HudLine(listOf(
        HudSpan("server tps: ", HudText.GRAY),
        HudSpan(String.format(Locale.ROOT, "%.1f", tps), tpsColor(tps)),
    ))

    private fun tpsColor(tps: Double): Int = when {
        tps >= GOOD_TPS -> HudText.GREEN
        tps >= OKAY_TPS -> HudText.YELLOW
        else -> HudText.RED
    }

    private const val PREVIEW_TPS = 19.9
    private const val GOOD_TPS = 18.0
    private const val OKAY_TPS = 15.0
}

internal class ServerTickMeter {
    private data class Sample(val gameTime: Long, val atMs: Long)

    private val samples = ArrayDeque<Sample>()

    fun record(gameTime: Long, nowMs: Long) {
        val last = samples.lastOrNull()
        if (last != null && (gameTime < last.gameTime || nowMs < last.atMs)) samples.clear()
        samples.addLast(Sample(gameTime, nowMs))
        while (samples.size > MAX_SAMPLES) samples.removeFirst()
    }

    fun tps(): Double? {
        if (samples.size < 2) return null
        val first = samples.first()
        val last = samples.last()
        val elapsed = last.atMs - first.atMs
        if (elapsed < MIN_SPAN_MS) return null
        return ((last.gameTime - first.gameTime) * 1000.0 / elapsed).coerceIn(0.0, MAX_TPS)
    }

    fun sinceLastUpdate(nowMs: Long): Long? = samples.lastOrNull()?.let { nowMs - it.atMs }

    fun reset() = samples.clear()

    private companion object {
        const val MAX_SAMPLES = 11
        const val MIN_SPAN_MS = 2_000L
        const val MAX_TPS = 20.0
    }
}
