package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.mining.MiningSuiteLogic.ForgeStatus
import dev.gsm.features.mining.MiningSuiteLogic.SkyMallPerk
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.formatShortDuration
import dev.gsm.util.nowMs

@GsmFeature
internal object ForgeTracker : Feature(
    "forge_tracker", "Forge & Sky Mall", "forge slots, ready alerts and sky mall perk", Category.MINING,
    glaciteIslands, defaultEnabled = true,
) {
    private val forgeHud = hud("forge_hud", "forge and sky mall", HudBounds(x = 8f, y = 8f))
    private val forgeReadyAlerts = toggle("forge_ready_alerts", "forge ready alerts", true)
    private val skyMallAlerts = toggle("sky_mall_alerts", "sky mall alerts", true)
    private val skyMallAlertPerks = multiSelect(
        "sky_mall_alert_perks", "sky mall alert perks",
        SkyMallPerk.entries.map(SkyMallPerk::label),
        SkyMallPerk.entries.map(SkyMallPerk::label).toSet(),
    )

    private val forge = MiningSuiteLogic.ForgeTracker()
    private var forgeDeadlines: Map<Int, Long> = emptyMap()
    private var skymallPerk: String? = null

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { updateTab(it.lines) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            MiningSuiteLogic.skymallPerk(event.plain)?.let { perk ->
                skymallPerk = perk
                val kind = SkyMallPerk.of(perk)
                if (skyMallAlerts.value && (kind == null || kind.label in skyMallAlertPerks.value)) {
                    PopupManager.banner("Sky Mall", perk, tag = "mining_suite_sky_mall")
                }
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, forgeHud, ::forgeDisplay)
    }

    override fun onEnable() {
        if (GsmMod.skyBlock.island in islands) updateTab(GsmMod.skyBlock.tabLines)
    }

    override fun onDisable() = clear()

    private fun updateTab(lines: List<String>) {
        val now = nowMs()
        val previous = forge.slots.associateBy { it.number }
        val ready = forge.updateTab(lines)
        forgeDeadlines = buildMap {
            for (slot in forge.slots) {
                val status = slot.status as? ForgeStatus.Running ?: continue
                val existing = forgeDeadlines[slot.number]?.takeIf { previous[slot.number] == slot }
                val deadline = existing ?: MiningSuiteLogic.parseClock(status.remaining)?.let { now + it } ?: continue
                put(slot.number, deadline)
            }
        }
        if (forgeReadyAlerts.value) {
            for (slot in ready) PopupManager.toast("Forge Ready", slot.item)
        }
    }

    private fun forgeDisplay(preview: Boolean): HudContent? {
        val slots = if (preview) listOf(
            MiningSuiteLogic.ForgeSlot(1, "Refined Mithril", ForgeStatus.Running("1h 12m")),
            MiningSuiteLogic.ForgeSlot(2, "Gemstone Mixture", ForgeStatus.Ready),
        ) else forge.slots
        val perk = if (preview) "+50 Mining Fortune" else skymallPerk
        val now = nowMs()
        if (slots.isEmpty() && perk == null) return null
        return HudContent(buildList {
            if (slots.isNotEmpty()) addAll(HudText.lines(emptyList(), "Forge").lines)
            for (slot in slots) {
                val label = "${slot.number}) ${slot.item}"
                val row = when (val status = slot.status) {
                    ForgeStatus.Ready -> HudText.value(label, "Ready", HudText.GREEN)
                    is ForgeStatus.Running -> {
                        val remaining = if (preview) null else forgeDeadlines[slot.number]?.minus(now)
                        val display = remaining?.let { formatShortDuration((it.coerceAtLeast(0) + 999) / 1_000) } ?: status.remaining
                        HudText.value(label, display, HudText.YELLOW)
                    }
                }
                addAll(row.lines)
            }
            if (perk != null) addAll(HudText.value("Sky Mall", perk, HudText.AQUA).lines)
        })
    }

    private fun clear() {
        forge.clear()
        forgeDeadlines = emptyMap()
        skymallPerk = null
    }
}
