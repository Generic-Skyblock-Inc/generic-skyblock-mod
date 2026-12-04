package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting

@GsmFeature
internal object CenturyRaffle : Feature(
    "century_raffle", "Century Raffle", "raffle reminder and task highlights", Category.EVENTS,
    defaultEnabled = true,
) {
    private val raffleReminder = toggle("raffle_reminder", "Reminder", true)
    private val raffleTasks = toggle("raffle_tasks", "Highlight Raffle Tasks", true)

    private var nextRaffleReminder = 0L
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) {
            if (GsmMod.skyBlock.inSkyBlock && ++ticks % SLOW_TICKS == 0) tickReminder(nowMs())
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::onContainer)
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            nextRaffleReminder = 0
        }
    }

    override fun onDisable() {
        nextRaffleReminder = 0
    }

    private fun tickReminder(now: Long) {
        if (!raffleReminder.value || now < nextRaffleReminder || !CakeLogic.raffleActive(GsmMod.skyBlock.scoreboardLines)) return
        nextRaffleReminder = now + RAFFLE_REMINDER_INTERVAL_MS
        PopupManager.toast("century raffle", "do your raffle tasks", tag = "century_raffle")
    }

    private fun onContainer(event: ContainerRenderEvent) {
        if (!raffleTasks.value || stripFormatting(event.screen.title.string).trim() != RAFFLE_TASKS_TITLE) return
        for (slot in event.screen.chestSlots()) {
            if (!slot.isActive || !slot.hasItem()) continue
            val complete = CakeLogic.raffleTaskState(SkyBlockItemUtil.metadata(slot.item).lore) ?: continue
            event.highlightSlot(slot, if (complete) GREEN else RED)
        }
    }

    private const val RAFFLE_TASKS_TITLE = "Raffle Tasks"
    private const val GREEN = 0x55FF55
    private const val RED = 0xFF5555
    private const val SLOW_TICKS = 20
    private const val RAFFLE_REMINDER_INTERVAL_MS = 2 * 3_600_000L
}
