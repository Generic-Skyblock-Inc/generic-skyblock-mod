package dev.gsm.features.general

import com.mojang.brigadier.LiteralMessage
import com.mojang.brigadier.StringReader
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType
import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.JsonStore
import dev.gsm.util.stripFormatting
import dev.gsm.util.sumDurationTokens
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.inventory.ChestMenu
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path
import kotlin.math.abs

internal object Reminders : Feature("reminders", "Reminders", "timers for buffs, forge, auctions and your own", Category.GENERAL) {
    private val logger = LoggerFactory.getLogger(Reminders::class.java)
    private val cookie = group("buffs") { toggle("booster_cookie", "booster cookie expiry", true) }
    private val godPotion = group("buffs") { toggle("god_potion", "god potion expiry", true) }
    private val buffLead = group("buffs") { slider("buff_lead_minutes", "warn minutes early", 0.0, 0.0..180.0) }
    private val forge = group("timers") { toggle("forge", "forge ready", true) }
    private val auctions = group("timers") { toggle("auctions", "auction ended", true) }
    private val auctionSold = group("timers") { toggle("auction_sold", "auction sold popup", true) }
    private val stonksAuction = group("timers") { toggle("stonks_auction", "stonks auction ended", true) }
    private val enchantedCloak = group("timers") { toggle("enchanted_cloak", "enchanted cloak ready", true) }
    private val book = ReminderBook()
    private val buffs = listOf(
        BuffWatch(ReminderParsers.Buff.BOOSTER_COOKIE, "booster cookie") { cookie.value },
        BuffWatch(ReminderParsers.Buff.GOD_POTION, "god potion") { godPotion.value },
    )
    private val store by lazy { ReminderStore(with(GsmPaths.default) { resolveFile(remindersFile) }) }
    private enum class LoadState { UNLOADED, LOADED, FAILED }

    private var loadState = LoadState.UNLOADED
    private var ticks = 0

    init {
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled }) {
            if (++ticks % CHECK_INTERVAL_TICKS == 0) fireDue(System.currentTimeMillis())
        }
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            if (!ensureLoaded()) return@listen
            val now = System.currentTimeMillis()
            var changed = false
            for (watch in buffs) {
                if (watch.allowed()) changed = watch.update(ReminderParsers.buffState(event.lines, watch.buff), now, leadMs(), book) || changed
            }
            if (changed) save()
            fireDue(now)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            if (auctionSold.value) ReminderParsers.auctionSale(event.plain)?.let { sale ->
                PopupManager.toast("auction sold", "${sale.item}, ${sale.price} coins", sound = SoundEvents.NOTE_BLOCK_PLING.value())
            }
            if (enchantedCloak.value) ReminderParsers.cloakReminder(event.plain, System.currentTimeMillis())?.let { reminder ->
                if (!ensureLoaded()) return@listen
                if (book.schedule(reminder)) save()
            }
        }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && screen.menu is ChestMenu) {
                ScreenEvents.remove(screen).register { if (enabled && GsmMod.skyBlock.inSkyBlock) capture(screen) }
            }
        }
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->
            dispatcher.register(literal("gsm").then(command()))
        }
    }

    override fun onEnable() {
        if (loadState == LoadState.FAILED) loadState = LoadState.UNLOADED
        ensureLoaded()
    }

    private fun leadMs(): Long = (buffLead.value * 60_000).toLong()

    private fun capture(screen: AbstractContainerScreen<*>) {
        val kind = ReminderParsers.containerKind(screen.title.string) ?: return
        val allowed = when (kind) {
            ReminderParsers.ContainerKind.FORGE -> forge.value
            ReminderParsers.ContainerKind.AUCTIONS -> auctions.value
            ReminderParsers.ContainerKind.STONKS -> stonksAuction.value
        }
        if (!allowed || !ensureLoaded()) return
        val menu = screen.menu as ChestMenu
        val now = System.currentTimeMillis()
        val slots = (0 until menu.rowCount * 9).map { index ->
            val stack = menu.slots[index].item
            val lore = stack.get(DataComponents.LORE)?.lines()?.map { stripFormatting(it.string) }.orEmpty()
            ReminderParsers.SlotText(stripFormatting(stack.hoverName.string), lore)
        }
        if (book.replaceGroup(kind.idPrefix, ReminderParsers.containerReminders(kind, slots, now))) save()
    }

    private fun fireDue(now: Long) {
        if (!ensureLoaded()) return
        val due = book.takeDue(now)
        if (due.isEmpty()) return
        for (reminder in due) {
            buffs.firstOrNull { it.id == reminder.id }?.fired(now)
            PopupManager.toast("reminder", reminder.label, sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "reminders:${reminder.id}")
            ClientFeedback.sendClientMessage(reminder.label)
        }
        save()
    }

    private fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("remind")
        .then(literal("list").executes(::listReminders))
        .then(literal("clear").executes { context ->
            updateCustom(context, "cleared your reminders", book::clearCustom)
        })
        .then(argument("time", ReminderDurationArgument)
            .then(argument("text", StringArgumentType.greedyString()).executes { context ->
                val millis = ReminderDurationArgument.get(context, "time")
                val text = StringArgumentType.getString(context, "text").trim()
                if (text.isEmpty()) {
                    context.source.sendError(Component.literal("use /gsm remind <time like 1h30m> <text>"))
                    return@executes 0
                }
                if (!enabled) {
                    context.source.sendError(Component.literal("turn on reminders first"))
                    return@executes 0
                }
                val now = System.currentTimeMillis()
                val dueAt = ReminderParsers.deadlineAfter(now, millis)
                if (dueAt == null) {
                    context.source.sendError(Component.literal("reminder time is too far away"))
                    return@executes 0
                }
                updateCustom(context, "reminding you in ${ReminderParsers.formatRemaining(millis)}") {
                    book.schedule(Reminder("${ReminderBook.CUSTOM_PREFIX}$now", text, dueAt))
                }
            }))

    private fun updateCustom(context: CommandContext<FabricClientCommandSource>, message: String, change: () -> Unit): Int {
        if (!ensureLoaded()) {
            context.source.sendError(Component.literal("couldnt read reminders"))
            return 0
        }
        val previous = book.all()
        change()
        if (!save()) {
            book.load(previous)
            context.source.sendError(Component.literal("couldnt save reminders"))
            return 0
        }
        context.source.sendFeedback(Component.literal(message))
        return 1
    }

    private fun listReminders(context: CommandContext<FabricClientCommandSource>): Int {
        if (!ensureLoaded()) {
            context.source.sendError(Component.literal("couldnt read reminders"))
            return 0
        }
        val now = System.currentTimeMillis()
        val pending = book.all().sortedBy(Reminder::dueAt)
        if (pending.isEmpty()) {
            context.source.sendFeedback(Component.literal("no reminders"))
            return 1
        }
        for (reminder in pending) {
            context.source.sendFeedback(Component.literal("${ReminderParsers.formatRemaining(reminder.dueAt - now)}, ${reminder.label}"))
        }
        return 1
    }

    private fun ensureLoaded(): Boolean {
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

    private fun save(): Boolean {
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

    private const val CHECK_INTERVAL_TICKS = 20
}

internal object ReminderDurationArgument : ArgumentType<Long> {
    private val invalid = SimpleCommandExceptionType(LiteralMessage("use a time like 1h30m"))

    override fun parse(reader: StringReader): Long {
        val start = reader.cursor
        val millis = ReminderParsers.commandDuration(reader.readUnquotedString())
        if (millis == null) {
            reader.cursor = start
            throw invalid.createWithContext(reader)
        }
        return millis
    }

    override fun getExamples(): Collection<String> = listOf("30m", "1h30m", "2d")

    fun get(context: CommandContext<*>, name: String): Long = context.getArgument(name, Long::class.javaObjectType)
}

@Serializable
internal data class Reminder(val id: String, val label: String, val dueAt: Long)

internal class ReminderStore(path: Path) :
    JsonStore<List<Reminder>>(path, "gsm-reminders-", ListSerializer(Reminder.serializer()), emptyList(), List<Reminder>::isEmpty)

internal class ReminderBook {
    private val pending = linkedMapOf<String, Reminder>()

    fun load(reminders: List<Reminder>) {
        pending.clear()
        for (reminder in reminders) pending[reminder.id] = reminder
    }

    fun all(): List<Reminder> = pending.values.toList()

    fun get(id: String): Reminder? = pending[id]

    fun schedule(reminder: Reminder): Boolean = pending.put(reminder.id, reminder) != reminder

    fun cancel(id: String): Boolean = pending.remove(id) != null

    fun replaceGroup(prefix: String, reminders: List<Reminder>): Boolean {
        val next = reminders.associateBy(Reminder::id)
        val stale = pending.keys.filter { it.startsWith(prefix) && it !in next }
        stale.forEach(pending::remove)
        var changed = stale.isNotEmpty()
        for (reminder in next.values) changed = schedule(reminder) || changed
        return changed
    }

    fun takeDue(now: Long): List<Reminder> {
        val due = pending.values.filter { it.dueAt <= now }
        for (reminder in due) pending.remove(reminder.id)
        return due
    }

    fun clearCustom() {
        pending.keys.removeIf { it.startsWith(CUSTOM_PREFIX) }
    }

    companion object {
        const val CUSTOM_PREFIX = "custom:"
    }
}

internal class BuffWatch(val buff: ReminderParsers.Buff, private val name: String, val allowed: () -> Boolean) {
    val id = "buff:${buff.key}"
    private var scheduledDeadline: Long? = null
    private var firedDeadline: Long? = null

    fun update(state: ReminderParsers.BuffState, now: Long, leadMs: Long, book: ReminderBook): Boolean = when (state) {
        ReminderParsers.BuffState.Unknown -> false
        ReminderParsers.BuffState.Inactive -> book.get(id)?.let { book.schedule(it.copy(dueAt = now)) } ?: false
        is ReminderParsers.BuffState.Active -> {
            val deadline = ReminderParsers.deadlineAfter(now, state.remainingMs)
            val fired = firedDeadline
            if (deadline == null || fired != null && deadline - fired <= RENEW_MARGIN_MS) {
                false
            } else {
                firedDeadline = null
                scheduledDeadline = deadline
                val label = if (leadMs > 0) "$name ends in ${ReminderParsers.formatRemaining(leadMs)}" else "$name ran out"
                val next = Reminder(id, label, deadline - leadMs)
                val current = book.get(id)
                val unchanged = current != null && current.label == next.label &&
                    abs(current.dueAt - next.dueAt) < RESCHEDULE_TOLERANCE_MS
                if (unchanged) false else book.schedule(next)
            }
        }
    }

    fun fired(now: Long) {
        firedDeadline = scheduledDeadline ?: now
    }

    private companion object {
        const val RENEW_MARGIN_MS = 3_600_000L
        const val RESCHEDULE_TOLERANCE_MS = 60_000L
    }
}

internal object ReminderParsers {
    enum class Buff(val key: String) { BOOSTER_COOKIE("booster_cookie"), GOD_POTION("god_potion") }

    sealed interface BuffState {
        data object Unknown : BuffState
        data object Inactive : BuffState
        data class Active(val remainingMs: Long) : BuffState
    }

    enum class ContainerKind(val idPrefix: String) { FORGE("forge:"), AUCTIONS("auction:"), STONKS("stonks:") }

    data class SlotText(val name: String, val lore: List<String>)

    data class Sale(val buyer: String, val item: String, val price: String)

    private val durationToken = Regex(
        """(\d+)\s*(years?|y|days?|d|hours?|h|minutes?|m|seconds?|s)(?![a-z])""", RegexOption.IGNORE_CASE,
    )
    private val commandDurationText = Regex("""(?:\d+[dhms])++""", RegexOption.IGNORE_CASE)
    private val godPotion = Regex("""God Potion(?::| active!)\s*(.+)""")
    private val stonksEnds = Regex("""Auction ends in:?\s*(.+)""")
    private val timeWarp = Regex("""TIME WARP! You have successfully warped time for your (.+?)!""")
    private val sale = Regex("""\[Auction] (\w{1,16}) bought (.+) for ([\d,.]+) coins(?: CLICK)?""")
    private const val COOKIE_HEADER = "Cookie Buff"
    private const val COOKIE_INACTIVE = "Not active!"
    private const val FORGE_TITLE = "The Forge"
    private const val FORGE_REMAINING = "Time Remaining:"
    private const val AUCTION_REMAINING = "Ends in:"
    private const val AUCTIONS_TITLE = "Manage Auctions"
    private const val STONKS_TITLE = "Stonks Auction"
    private const val STONKS_BID_SLOT = 11
    private const val STONKS_ID = "stonks:next"
    private const val CLOAK_PREFIX = "cloak:"
    private const val CLOAK_COOLDOWN_MS = 48 * 3_600_000L

    fun duration(text: String): Long? = sumDurationTokens(durationToken.findAll(text))

    fun commandDuration(text: String): Long? {
        val clean = text.trim()
        if (!commandDurationText.matches(clean)) return null
        return duration(clean)?.takeIf { it > 0 }
    }

    fun deadlineAfter(now: Long, millis: Long): Long? =
        if (millis < 0 || now > Long.MAX_VALUE - millis) null else now + millis

    fun buffState(lines: List<String>, buff: Buff): BuffState {
        val clean = lines.map { stripFormatting(it).trim() }
        return when (buff) {
            Buff.BOOSTER_COOKIE -> {
                val header = clean.indexOf(COOKIE_HEADER)
                val value = clean.getOrNull(header + 1)
                when {
                    header < 0 || value == null -> BuffState.Unknown
                    value.startsWith(COOKIE_INACTIVE) -> BuffState.Inactive
                    else -> duration(value)?.let(BuffState::Active) ?: BuffState.Unknown
                }
            }
            Buff.GOD_POTION -> clean.firstNotNullOfOrNull { godPotion.find(it)?.groupValues?.get(1) }
                ?.let(::duration)?.let(BuffState::Active) ?: BuffState.Unknown
        }
    }

    fun containerKind(title: String): ContainerKind? {
        val clean = stripFormatting(title).trim()
        return when {
            clean == FORGE_TITLE -> ContainerKind.FORGE
            clean == AUCTIONS_TITLE -> ContainerKind.AUCTIONS
            clean == STONKS_TITLE -> ContainerKind.STONKS
            else -> null
        }
    }

    fun containerReminders(kind: ContainerKind, slots: List<SlotText>, now: Long): List<Reminder> = when (kind) {
        ContainerKind.FORGE -> timedSlots(slots, FORGE_REMAINING, now) { index, slot, dueAt ->
            Reminder("${kind.idPrefix}$index", "forge ready: ${slot.name}", dueAt)
        }
        ContainerKind.AUCTIONS -> {
            val seen = mutableSetOf<String>()
            timedSlots(slots, AUCTION_REMAINING, now) { index, slot, dueAt ->
                val base = "${kind.idPrefix}${slot.name}"
                val id = if (seen.add(base)) base else "${kind.idPrefix}$index:${slot.name}"
                Reminder(id, "auction ended: ${slot.name}", dueAt)
            }
        }
        ContainerKind.STONKS -> listOfNotNull(
            slots.getOrNull(STONKS_BID_SLOT)?.lore?.firstNotNullOfOrNull { stonksEnds.find(it)?.groupValues?.get(1) }
                ?.let(::duration)?.let { deadlineAfter(now, it) }?.let { Reminder(STONKS_ID, "stonks auction ended", it) },
        )
    }

    private inline fun timedSlots(slots: List<SlotText>, marker: String, now: Long, build: (Int, SlotText, Long) -> Reminder): List<Reminder> =
        slots.mapIndexedNotNull { index, slot ->
            val remaining = slot.lore.firstOrNull { it.startsWith(marker) }?.removePrefix(marker)?.let(::duration)
                ?: return@mapIndexedNotNull null
            val dueAt = deadlineAfter(now, remaining) ?: return@mapIndexedNotNull null
            build(index, slot, dueAt)
        }

    fun cloakReminder(line: String, now: Long): Reminder? {
        val boost = timeWarp.matchEntire(stripFormatting(line).trim())?.groupValues?.get(1)?.lowercase() ?: return null
        return Reminder("$CLOAK_PREFIX$boost", "enchanted cloak ready: $boost", now + CLOAK_COOLDOWN_MS)
    }

    fun auctionSale(line: String): Sale? {
        val match = sale.matchEntire(stripFormatting(line).trim()) ?: return null
        return Sale(match.groupValues[1], match.groupValues[2], match.groupValues[3])
    }

    fun formatRemaining(millis: Long): String {
        val positive = millis.coerceAtLeast(0)
        val totalMinutes = positive / 60_000 + if (positive % 60_000 == 0L) 0 else 1
        val days = totalMinutes / 1_440
        val hours = totalMinutes % 1_440 / 60
        val minutes = totalMinutes % 60
        return buildList {
            if (days > 0) add("${days}d")
            if (hours > 0) add("${hours}h")
            if (minutes > 0 || (days == 0L && hours == 0L)) add("${minutes}m")
        }.joinToString(" ")
    }
}
