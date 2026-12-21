package dev.gsm.features.foraging

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.farming.FarmingStatsLogic
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.nowMs

@GsmFeature
internal object RainTimer : Feature(
    "rain_timer", "Rain Timer", "time left on park rain", Category.FORAGING, setOf(SkyBlockIsland.THE_PARK),
) {
    private val hud = hud("rain_hud", "Rain", HudBounds(x = 0f, y = 28f, anchor = HudAnchor.TOP_CENTER), listOf("rain: 2m 30s"))

    private val timer = RainTimerLogic.Timer()

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            RainTimerLogic.tabRain(event.lines)?.let { timer.onTab(it, nowMs()) }
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && RainTimerLogic.addedRain(event.plain)) timer.onRainAdded(nowMs())
        }
        GsmMod.events.subscribe<WorldChangeEvent> { timer.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { timer.clear() }
        HudManager.registerLineHud(this, hud, preview = { listOf(rainLine("2m 30s")) }, lines = ::hudLines)
    }

    override fun onEnable() {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island !in islands) return
        RainTimerLogic.tabRain(GsmMod.skyBlock.tabLines)?.let { timer.onTab(it, nowMs()) }
    }

    override fun onDisable() = timer.clear()

    private fun hudLines(): List<HudLine> {
        if (GsmMod.skyBlock.island != SkyBlockIsland.THE_PARK) return emptyList()
        val left = timer.remaining(nowMs()) ?: return emptyList()
        return listOf(rainLine(FarmingStatsLogic.span(left)))
    }

    private fun rainLine(left: String): HudLine = HudText.line("rain", left, HudText.AQUA)
}
