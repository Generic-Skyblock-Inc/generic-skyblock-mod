package dev.gsm.features.crimson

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
import dev.gsm.features.crimson.CrimsonIsleParser.BossPhase
import dev.gsm.features.crimson.CrimsonIsleParser.ChatNotice
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.nowMs

@GsmFeature
internal object CrimsonBosses : Feature(
    "crimson_bosses", "Crimson Bosses", "boss respawn timers, alerts, dailies and volcano",
    Category.CRIMSON,
    islands = setOf(SkyBlockIsland.CRIMSON_ISLE), defaultEnabled = true,
) {
    private val showHud = toggle("show_hud", "Boss HUD", true)
    private val bossHud = hud(
        "boss_hud", "Bosses and Dailies", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT),
        listOf("Bladesoul: Respawn in ~01:42", "Faction Quests: 2/5", "Heavy Pearls: 1/3", "Volcano: EXPLOSIVE"),
        toggle = showHud,
    )
    private val volcanoExplosivity = toggle("volcano_explosivity", "Volcano Explosivity", true, visibleWhen = { showHud.value })
    private val bossAlerts = toggle("boss_alerts", "Boss Alerts", true)

    private val parser = CrimsonIsleParser()

    @Volatile
    private var volcano: String? = null

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<TabListUpdateEvent>(GsmMod.events) { updateTab(it.lines) }
        GsmMod.events.subscribe<WorldChangeEvent> {
            parser.clearWorld()
            volcano = null
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, bossHud, preview = ::previewLines) {
            val volcanoLine = volcano?.takeIf { volcanoExplosivity.value }?.let { listOf(HudText.line("Volcano", it)) }.orEmpty()
            parser.bossHudLines(nowMs()) + parser.dailyHudLines + volcanoLine
        }
    }

    private fun previewLines(): List<HudLine> {
        val sample = CrimsonIsleParser()
        sample.updateTab(listOf("Faction Quests: 2/5", "Heavy Pearls: 1/3"))
        return listOf(HudText.line("Bladesoul", "Respawn in ~01:42")) + sample.dailyHudLines + HudText.line("Volcano", "EXPLOSIVE")
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE) updateTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() = clear()

    private fun updateTab(lines: List<String>) {
        parser.updateTab(lines)
        volcano = VolcanoStatus.parse(lines)
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        val notice = parser.observeChat(event.plain, nowMs()) as? ChatNotice.BossUpdate ?: return
        if (bossAlerts.value) {
            val color = if (notice.phase == BossPhase.DEFEATED) HudText.GOOD else HudText.WARN
            PopupManager.banner(
                notice.boss.label, notice.phase.label, color, tag = "crimson_isle:${notice.boss.name}",
            )
        }
    }

    private fun clear() {
        parser.reset()
        volcano = null
    }
}
