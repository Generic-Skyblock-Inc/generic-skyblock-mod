package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.nowMs

@GsmFeature
internal object WinterIsland : Feature(
    "winter_island", "Winter Island", "jyrre timer and frozen treasure tracker", Category.EVENTS,
    defaultEnabled = true,
) {
    private val jyrreTimer = toggle("jyrre_timer", "Jyrre Timer", true)
    private val jyrreExpiredAlert = toggle("jyrre_expired_alert", "Jyrre Expired Alert", true, visibleWhen = jyrreTimer::value)
    private val frozenTreasure = toggle("frozen_treasure", "Frozen Treasure Tracker", true)
    private val winterHud = hud(
        "winter_hud", "Winter", HudBounds(x = 8f, y = 152f),
        listOf("jyrre: 42m 10s", "frozen treasures: 120", "ice: 35.2K, 12K/h"),
        onToggle = { on ->
            jyrreTimer.value = on
            frozenTreasure.value = on
        },
    ) { jyrreTimer.value || frozenTreasure.value }

    private val treasures = WinterLogic.TreasureTracker()
    private var jyrreEndsAt: Long? = null
    private var jyrreExpiredNotified = false

    init {
        action("reset_frozen_treasure", "Reset Frozen Treasure Tracker", visibleWhen = frozenTreasure::value) { treasures.reset() }
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events) {
            if (GsmMod.skyBlock.inSkyBlock) tickJyrre(nowMs())
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            clearTimers()
        }
        HudManager.registerLineHud(this, winterHud, preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() = clearTimers()

    private fun clearTimers() {
        treasures.reset()
        jyrreEndsAt = null
        jyrreExpiredNotified = false
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return
        val plain = event.plain
        val now = nowMs()
        WinterLogic.jyrreDurationMs(plain)?.let { duration ->
            if (jyrreTimer.value) {
                jyrreEndsAt = now + duration
                jyrreExpiredNotified = false
            }
            return
        }
        if (frozenTreasure.value && GsmMod.skyBlock.island == SkyBlockIsland.JERRYS_WORKSHOP) treasures.chat(plain, now)
    }

    private fun tickJyrre(now: Long) {
        val endsAt = jyrreEndsAt ?: return
        if (now > endsAt + EXPIRED_SHOWN_MS || !jyrreTimer.value) {
            jyrreEndsAt = null
            return
        }
        if (now < endsAt || jyrreExpiredNotified) return
        jyrreExpiredNotified = true
        if (jyrreExpiredAlert.value) PopupManager.toast("jyrre expired", "drink another bottle", tag = "winter_jyrre")
    }

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val now = nowMs()
        return buildList {
            if (jyrreTimer.value) jyrreEndsAt?.let { add(WinterLogic.jyrreLine(it - now)) }
            if (frozenTreasure.value && GsmMod.skyBlock.island == SkyBlockIsland.JERRYS_WORKSHOP) addAll(treasures.lines(now))
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        WinterLogic.jyrreLine(PREVIEW_JYRRE_MS),
        WinterLogic.treasuresLine(120),
        WinterLogic.iceLine(35_200, 12_000),
    )

    private const val EXPIRED_SHOWN_MS = 60_000L
    private const val PREVIEW_JYRRE_MS = 2_530_000L
}
