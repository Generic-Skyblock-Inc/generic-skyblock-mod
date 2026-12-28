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
import dev.gsm.features.dungeons.DungeonState
import dev.gsm.features.hud.ReminderParsers
import dev.gsm.features.hud.ReminderSchedule
import dev.gsm.features.mining.MiningSuiteLogic.ForgeStatus
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatShortDuration
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object Forge : Feature(
    "forge", "Forge", "forge slots and ready reminders", Category.MINING,
    glaciteIslands, defaultEnabled = true,
) {
    private val showHud = toggle("show_hud", "Forge HUD", true)
    private val forgeHud = hud("forge_hud", "Forge", HudBounds(x = 8f, y = 188f), toggle = showHud)
    private val forgeReadyAlerts = group("Reminders") {
        toggle("forge_ready_alerts", "Forge Reminder", true)
            .describedAs("reminds you while forge items are ready to claim")
    }
    private val reminderDelay = group("Reminders") {
        stepper("reminder_delay", "Reminder Delay", 1.0, 1.0..30.0, 1.0, visibleWhen = { forgeReadyAlerts.value }) { "${it.toInt()}m" }
            .describedAs("minutes between reminders")
    }
    private val reminderAction = group("Reminders") {
        dropdown(
            "reminder_action",
            "Click Action",
            ForgeReminderAction.entries.map(ForgeReminderAction::label),
            ForgeReminderAction.WARP.label,
            visibleWhen = { forgeReadyAlerts.value },
        )
    }
    private val skipWhenBusy = group("Reminders") {
        toggle("skip_when_busy", "Skip When Busy", false, visibleWhen = { forgeReadyAlerts.value })
            .describedAs("pauses reminders in dungeons, kuudra, mineshafts, rift, dark auction or safari")
    }

    private val forge = MiningSuiteLogic.ForgeTracker()
    private val reminderTimers = ProfileReminderTimers()
    private var forgeDeadlines: Map<Int, Long> = emptyMap()
    private var ticks = 0

    init {
        listen<TabListUpdateEvent>(GsmMod.events) { updateTab(it.lines) }
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled }) {
            if (++ticks % REMINDER_CHECK_TICKS == 0) announceDueReminders()
        }
        ReminderSchedule.watchContainer(ReminderParsers.ContainerKind.FORGE) { enabled && forgeReadyAlerts.value }
        GsmMod.events.subscribe<WorldChangeEvent> { clearTab() }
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
                val deadline = existing
                    ?: MiningSuiteLogic.parseClock(status.remaining)?.takeIf { ForgeLogic.countsMinutes(status.remaining) }?.let { now + it }
                    ?: continue
                put(slot.number, deadline)
            }
        }
        val reminders = if (forgeReadyAlerts.value && ForgeLogic.hasForgeSection(lines)) ReminderSchedule.writableFor(lines) else null
        if (reminders != null) {
            val wallNow = System.currentTimeMillis()
            val existing = reminders.book.all().filter(ReminderParsers.ContainerKind.FORGE::owns)
            val synced = ForgeLogic.syncTabSlots(existing, forge.slots, wallNow)
            if (reminders.book.replaceGroup(ReminderParsers.ContainerKind.FORGE.idPrefix, synced)) {
                reminders.save()
            }
            if (ready.isNotEmpty()) announceDueReminders()
        }
    }

    private fun announceDueReminders() {
        if (!forgeReadyAlerts.value) {
            reminderTimers.reset()
            return
        }
        if (!GsmMod.skyBlock.inSkyBlock) return
        val profile = ReminderSchedule.profileKey ?: return
        val now = System.currentTimeMillis()
        val dueItems = ReminderSchedule.due(now, ReminderParsers.ContainerKind.FORGE::owns)
            ?.map(ForgeLogic::itemName) ?: return
        val busy = viewingForgeScreen() ||
            (skipWhenBusy.value && ForgeLogic.isBusy(GsmMod.skyBlock.island, DungeonState.runFinished))
        val delayMs = reminderDelay.value.toLong().coerceAtLeast(1L) * 60_000L
        val items = reminderTimers.dueToAnnounce(profile, dueItems, now, delayMs, busy) ?: return
        val summary = ForgeLogic.formatReadyItems(items)
        PopupManager.toast("Forge ready", summary, sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = REMINDER_TAG)
        ClientFeedback.sendComponent(buildReminderMessage(summary))
    }

    private fun viewingForgeScreen(): Boolean {
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return false
        return ReminderParsers.containerKind(screen.title.string) == ReminderParsers.ContainerKind.FORGE
    }

    private fun buildReminderMessage(summary: String): Component {
        val message = ClientFeedback.chatMessage("forge ready: $summary")
        val action = ForgeReminderAction.fromLabel(reminderAction.value)
        for (button in ForgeLogic.buttons(action)) {
            val chip = Component.empty().withStyle { style ->
                style.withClickEvent(ClickEvent.RunCommand(button.command))
                    .withHoverEvent(HoverEvent.ShowText(Component.literal(button.hover)))
            }
                .append(Component.literal("[").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(button.label).withStyle { it.withColor(ChatFormatting.GOLD).withUnderlined(true) })
                .append(Component.literal("]").withStyle(ChatFormatting.YELLOW))
            message.append(" ").append(chip)
        }
        return message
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
                val value = when (val status = slot.status) {
                    ForgeStatus.Ready -> HudSpan("Ready", HudText.GOOD)
                    is ForgeStatus.Running -> {
                        val remaining = if (preview) null else forgeDeadlines[slot.number]?.minus(now)
                        val display = remaining?.let { formatShortDuration((it.coerceAtLeast(0) + 999) / 1_000) } ?: status.remaining
                        HudSpan(display, HudText.WARN)
                    }
                }
                val id = HudItems.idOf(slot.item)
                add(HudLine(listOf(
                    HudSpan("${slot.number}) ", HudText.MUTED), HudSpan(slot.item, HudItems.color(id)), HudSpan(": ", HudText.LABEL), value,
                ), HudItems.icon(id)))
            }
        })
    }

    private fun clearTab() {
        forge.clear()
        forgeDeadlines = emptyMap()
    }

    private fun clear() {
        clearTab()
        reminderTimers.reset()
    }

    private const val REMINDER_CHECK_TICKS = 20
    private const val REMINDER_TAG = "forge:reminder"
}

internal class ProfileReminderTimers {
    private val timers = HashMap<String, ForgeLogic.ReminderTimer>()

    fun dueToAnnounce(profile: String, dueItems: List<String>, now: Long, delayMs: Long, busy: Boolean): List<String>? =
        timers.getOrPut(profile) { ForgeLogic.ReminderTimer() }.dueToAnnounce(dueItems, now, delayMs, busy)

    fun reset() = timers.clear()
}
