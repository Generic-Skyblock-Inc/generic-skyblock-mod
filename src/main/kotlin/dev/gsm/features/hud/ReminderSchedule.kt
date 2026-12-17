package dev.gsm.features.hud

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.features.inventory.ProfileScoped
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.inventory.ChestMenu
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path
import java.util.UUID

internal object ReminderSchedule {
    private val logger = LoggerFactory.getLogger(ReminderSchedule::class.java)
    private val profiles = ProfileScoped.tracked("reminders") { uuid, profile ->
        ReminderFile.profile(GsmPaths.default, uuid, profile, openAccount(uuid))
    }
    private var accountFile: Pair<UUID, ReminderFile?>? = null

    val profile: ReminderFile? get() = profiles.current

    val writableProfile: ReminderFile? get() = profiles.writable

    val profileKey: String? get() = profiles.key

    fun writableFor(tabLines: List<String>): ReminderFile? = profiles.writableFor(tabLines)

    fun account(): ReminderFile? = sessionAccount()?.let(::openAccount)?.takeIf(ReminderFile::ensureLoaded)

    private fun sessionAccount(): UUID? = Minecraft.getInstance()?.user?.profileId

    private fun openAccount(uuid: UUID): ReminderFile? {
        accountFile?.takeIf { it.first == uuid }?.let { return it.second }
        val file = try {
            ReminderFile.account(GsmPaths.default, uuid)
        } catch (error: Exception) {
            if (error !is IOException && error !is SecurityException) throw error
            logger.warn("Could not open account reminders", error)
            null
        }
        accountFile = uuid to file
        return file
    }

    fun retryLoad() {
        sessionAccount()?.let(::openAccount)?.retryLoad()
    }

    fun due(now: Long, owned: (Reminder) -> Boolean): List<Reminder>? = writableProfile?.book?.due(now, owned)

    fun takeDue(now: Long, owned: (Reminder) -> Boolean): List<Reminder> =
        listOfNotNull(writableProfile, account()).flatMap { it.takeDue(now, owned) }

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
        val file = writableProfile ?: return
        val menu = screen.menu as ChestMenu
        val now = System.currentTimeMillis()
        val slots = (0 until menu.rowCount * 9).map { index ->
            val stack = menu.slots[index].item
            val lore = stack.get(DataComponents.LORE)?.lines()?.map { stripFormatting(it.string) }.orEmpty()
            ReminderParsers.SlotText(stripFormatting(stack.hoverName.string), lore)
        }
        if (file.book.replaceGroup(kind.idPrefix, ReminderParsers.containerReminders(kind, slots, now))) file.save()
    }
}

internal class ReminderFile(private val store: ReminderStore) {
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

    fun takeDue(now: Long, owned: (Reminder) -> Boolean): List<Reminder> {
        val due = book.takeDue(now, owned)
        if (due.isNotEmpty()) save()
        return due
    }

    private fun merge(reminders: List<Reminder>): Boolean {
        if (!ensureLoaded()) return false
        val previous = book.all()
        var changed = false
        for (reminder in reminders) {
            book.schedule(unmerged(reminder) ?: continue)
            changed = true
        }
        if (!changed || save()) return true
        book.load(previous)
        return false
    }

    private fun unmerged(reminder: Reminder): Reminder? {
        val custom = reminder.id.startsWith(ReminderBook.CUSTOM_PREFIX)
        return when {
            custom && book.all().any { it.label == reminder.label && it.dueAt == reminder.dueAt } -> null
            book.get(reminder.id) == null -> reminder
            !custom -> null
            else -> reminder.copy(id = generateSequence(1) { it + 1 }.map { "${reminder.id}-$it" }.first { book.get(it) == null })
        }
    }

    private fun adopt(claimed: Path, account: ReminderFile?) {
        try {
            val old = ReminderStore(claimed)
            val (custom, game) = old.load().partition { it.id.startsWith(ReminderBook.CUSTOM_PREFIX) }
            if (game.isEmpty() && custom.isEmpty() || !merge(game)) return
            if (game.isNotEmpty()) old.save(custom)
            if (custom.isNotEmpty() && account?.merge(custom) == true) old.save(emptyList())
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException && error !is SecurityException) throw error
            logger.warn("Could not move old reminders", error)
        }
    }

    companion object {
        private val logger = LoggerFactory.getLogger(ReminderFile::class.java)

        fun profile(paths: GsmPaths, uuid: UUID, profile: String, account: ReminderFile?): ReminderFile {
            val claimed = paths.claimShared(paths.resolveFile(paths.remindersFile), uuid.toString(), profile)
            val file = ReminderFile(ReminderStore(paths.profileFile(uuid.toString(), profile, "reminders", "reminders")))
            if (!file.ensureLoaded()) throw IOException("reminders for $profile are unreadable")
            file.adopt(claimed, account)
            return file
        }

        fun account(paths: GsmPaths, uuid: UUID): ReminderFile =
            ReminderFile(ReminderStore(paths.accountFile(uuid.toString(), "reminders")))
    }
}
