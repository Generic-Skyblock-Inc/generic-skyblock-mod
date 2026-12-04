package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.general.ReminderParsers
import dev.gsm.features.general.ReminderSchedule
import dev.gsm.features.mining.MiningSuiteLogic.ForgeStatus
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.formatShortDuration
import dev.gsm.util.nowMs

@GsmFeature
internal object Forge : Feature(
    "forge", "Forge", "forge slots and ready alerts", Category.MINING,
    glaciteIslands, defaultEnabled = true,
) {
    private val forgeHud = hud("forge_hud", "Forge", HudBounds(x = 8f, y = 8f))
    private val forgeReadyAlerts = toggle("forge_ready_alerts", "Forge Ready Alerts", true)

    private val forge = MiningSuiteLogic.ForgeTracker()
    private var forgeDeadlines: Map<Int, Long> = emptyMap()
    private var ticks = 0

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { updateTab(it.lines) }
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled }) {
            if (++ticks % REMINDER_CHECK_TICKS == 0) announceDueReminders()
        }
        ReminderSchedule.watchContainer(ReminderParsers.ContainerKind.FORGE) { enabled && forgeReadyAlerts.value }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, forgeHud, ::forgeDisplay)
    }

    override fun onEnable() {
        ReminderSchedule.retryLoad()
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

    private fun announceDueReminders() {
        val due = ReminderSchedule.takeDue(System.currentTimeMillis(), ReminderParsers.ContainerKind.FORGE::owns)
        if (!forgeReadyAlerts.value) return
        val trackedInTab = forge.slots.mapTo(HashSet()) { ReminderParsers.forgeReadyLabel(it.item) }
        due.filterNot { it.label in trackedInTab }.forEach(ReminderSchedule::announce)
    }

    private fun forgeDisplay(preview: Boolean): HudContent? {
        val slots = if (preview) listOf(
            MiningSuiteLogic.ForgeSlot(1, "Refined Mithril", ForgeStatus.Running("1h 12m")),
            MiningSuiteLogic.ForgeSlot(2, "Gemstone Mixture", ForgeStatus.Ready),
        ) else forge.slots
        if (slots.isEmpty()) return null
        val now = nowMs()
        return HudContent(buildList {
            add(HudText.title("Forge"))
            for (slot in slots) {
                val label = "${slot.number}) ${slot.item}"
                val row = when (val status = slot.status) {
                    ForgeStatus.Ready -> HudText.value(label, "Ready", HudText.GOOD)
                    is ForgeStatus.Running -> {
                        val remaining = if (preview) null else forgeDeadlines[slot.number]?.minus(now)
                        val display = remaining?.let { formatShortDuration((it.coerceAtLeast(0) + 999) / 1_000) } ?: status.remaining
                        HudText.value(label, display, HudText.WARN)
                    }
                }
                addAll(row.lines)
            }
        })
    }

    private fun clear() {
        forge.clear()
        forgeDeadlines = emptyMap()
    }

    private const val REMINDER_CHECK_TICKS = 20
}
