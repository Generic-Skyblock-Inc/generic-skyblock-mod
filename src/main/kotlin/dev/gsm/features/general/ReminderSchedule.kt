package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.inventory.ChestMenu
import org.slf4j.LoggerFactory
import java.io.IOException

internal object ReminderSchedule {
    private val logger = LoggerFactory.getLogger(ReminderSchedule::class.java)
    private val store by lazy { ReminderStore(with(GsmPaths.default) { resolveFile(remindersFile) }) }
    private enum class LoadState { UNLOADED, LOADED, FAILED }

    private var loadState = LoadState.UNLOADED
    val book = ReminderBook()

    fun retryLoad() {
        if (loadState == LoadState.FAILED) loadState = LoadState.UNLOADED
        ensureLoaded()
    }

    fun ensureLoaded(): Boolean {
        if (loadState != LoadState.UNLOADED) return loadState == LoadState.LOADED
        try {
            book.load(store.load())
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException && error !is SecurityException) throw error
            loadState = LoadState.FAILED
            logger.warn("Could not read reminders", error)
            return false
        }
        loadState = LoadState.LOADED
        return true
    }

    fun save(): Boolean {
        if (loadState != LoadState.LOADED) return false
        try {
            store.save(book.all())
        } catch (error: Exception) {
            if (error !is IOException && error !is SecurityException) throw error
            logger.warn("Could not save reminders", error)
            return false
        }
        return true
    }

    fun due(now: Long, owned: (Reminder) -> Boolean): List<Reminder> =
        if (!ensureLoaded()) emptyList() else book.due(now, owned)

    fun takeDue(now: Long, owned: (Reminder) -> Boolean): List<Reminder> {
        if (!ensureLoaded()) return emptyList()
        val due = book.takeDue(now, owned)
        if (due.isNotEmpty()) save()
        return due
    }

    fun announce(reminder: Reminder) {
        PopupManager.toast("reminder", reminder.label, sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "reminders:${reminder.id}")
        ClientFeedback.sendClientMessage(reminder.label)
    }

    fun watchContainer(kind: ReminderParsers.ContainerKind, allowed: () -> Boolean) {
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && screen.menu is ChestMenu) {
                ScreenEvents.remove(screen).register {
                    if (allowed() && GsmMod.skyBlock.inSkyBlock && ReminderParsers.containerKind(screen.title.string) == kind) {
                        capture(screen, kind)
                    }
                }
            }
        }
    }

    private fun capture(screen: AbstractContainerScreen<*>, kind: ReminderParsers.ContainerKind) {
        if (!ensureLoaded()) return
        val menu = screen.menu as ChestMenu
        val now = System.currentTimeMillis()
        val slots = (0 until menu.rowCount * 9).map { index ->
            val stack = menu.slots[index].item
            val lore = stack.get(DataComponents.LORE)?.lines()?.map { stripFormatting(it.string) }.orEmpty()
            ReminderParsers.SlotText(stripFormatting(stack.hoverName.string), lore)
        }
        if (book.replaceGroup(kind.idPrefix, ReminderParsers.containerReminders(kind, slots, now))) save()
    }
}
