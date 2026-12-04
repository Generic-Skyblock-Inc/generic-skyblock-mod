package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.crimson.CrimsonIsleParser.ChatNotice
import dev.gsm.features.crimson.CrimsonIsleParser.Tier
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.nowMs

@GsmFeature
internal object TrophyFishSession : Feature(
    "trophy_fish_session", "Trophy Fish Session", "session trophy fish tracker and rare catch popups", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.CRIMSON_ISLE), defaultEnabled = true,
) {
    private const val GOLD = 0xFFFFAA00.toInt()

    private val trophyHud = hud(
        "trophy_hud", "Trophy Fish Session", HudBounds(x = 8f, y = 8f),
        listOf(
            "Session total: 9", "Diamond: 1   Gold: 1", "Silver: 3   Bronze: 4",
            "Last catch: Blobfish (Diamond)", "Unique fish: 5", "Since Golden Fish / Diamond: 0",
        ),
    )
    private val hideEmptyTrophyHud = toggle("hide_empty_trophy_hud", "Hide When Empty", true)
    private val trophyFishPopups = toggle("trophy_fish_popups", "Gold and Diamond Alerts", true)

    private val parser = CrimsonIsleParser()

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        GsmMod.events.subscribe<ServerDisconnectEvent> { parser.reset() }
        HudManager.registerTextHud(this, trophyHud, "Trophy Fish", ::trophyLines)
    }

    override fun onDisable() = parser.reset()

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        val notice = parser.observeChat(event.plain, nowMs()) as? ChatNotice.TrophyCatch ?: return
        if (trophyFishPopups.value && (notice.tier == Tier.GOLD || notice.tier == Tier.DIAMOND)) {
            val tier = notice.tier.label.lowercase()
            val subtitle = if (notice.isNew) "$tier, first catch" else tier
            val color = if (notice.tier == Tier.DIAMOND) HudText.AQUA else GOLD
            PopupManager.toast(notice.name, subtitle, color)
        }
    }

    private fun trophyLines(): List<String> {
        val total = parser.totalCatches
        if (total == 0 && hideEmptyTrophyHud.value) return emptyList()
        val last = parser.lastCatch?.let { "${it.name} (${it.tier.label})" } ?: "-"
        return listOf(
            "Session total: $total",
            "Diamond: ${parser.catches(Tier.DIAMOND)}   Gold: ${parser.catches(Tier.GOLD)}",
            "Silver: ${parser.catches(Tier.SILVER)}   Bronze: ${parser.catches(Tier.BRONZE)}",
            "Last catch: $last",
            "Unique fish: ${parser.uniqueFish.size}",
            "Since Golden Fish / Diamond: ${parser.catchesSinceGoldenFishOrDiamond}",
        )
    }
}
