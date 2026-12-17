package dev.gsm.features.hud

import net.minecraft.commands.SharedSuggestionProvider
import java.util.concurrent.CompletableFuture
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.LiteralMessage
import com.mojang.brigadier.StringReader
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ClientFeedback
import dev.gsm.util.JsonStore
import dev.gsm.util.stripFormatting
import dev.gsm.util.sumDurationTokens
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import java.nio.file.Path
import kotlin.math.abs

@GsmFeature
internal object Reminders : Feature("reminders", "Reminders", "timers for buffs, stonks auction, cloak and your own", Category.HUD) {
    private val cookie = group("Buffs") { toggle("booster_cookie", "Booster Cookie Expiry", true) }
    private val godPotion = group("Buffs") { toggle("god_potion", "God Potion Expiry", true) }
    private val buffLead = group("Buffs") { slider("buff_lead_minutes", "Warn Minutes Early", 0.0, 0.0..180.0) }
    private val stonksAuction = group("Timers") { toggle("stonks_auction", "Stonks Auction Ended", true) }
    private val enchantedCloak = group("Timers") { toggle("enchanted_cloak", "Enchanted Cloak Ready", true) }
    private val buffs = listOf(
        BuffWatch(ReminderParsers.Buff.BOOSTER_COOKIE, "booster cookie") { cookie.value },
        BuffWatch(ReminderParsers.Buff.GOD_POTION, "god potion") { godPotion.value },
    )
    private var buffFile: ReminderFile? = null
    private var ticks = 0

    init {
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled }) {
            if (++ticks % CHECK_INTERVAL_TICKS == 0) fireDue(System.currentTimeMillis())
        }
        listen<TabListUpdateEvent>(GsmMod.events) { event ->
            val now = System.currentTimeMillis()
            ReminderSchedule.writableFor(event.lines)?.let { updateBuffs(it, event.lines, now) }
            fireDue(now)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            if (enchantedCloak.value) ReminderParsers.cloakReminder(event.plain, System.currentTimeMillis())?.let { reminder ->
                val file = ReminderSchedule.writableProfile ?: return@listen
                if (file.book.schedule(reminder)) file.save()
            }
        }
        ReminderSchedule.watchContainer(ReminderParsers.ContainerKind.STONKS) { enabled && stonksAuction.value }
    }

    override fun onEnable() = ReminderSchedule.retryLoad()

    private fun leadMs(): Long = (buffLead.value * 60_000).toLong()

    private fun updateBuffs(file: ReminderFile, lines: List<String>, now: Long) {
        if (file !== buffFile) {
            buffs.forEach(BuffWatch::reset)
            buffFile = file
        }
        var changed = false
        for (watch in buffs) {
            if (watch.allowed()) changed = watch.update(ReminderParsers.buffState(lines, watch.buff), now, leadMs(), file.book) || changed
        }
        if (changed) file.save()
    }

    private fun fireDue(now: Long) {
        for (reminder in ReminderSchedule.takeDue(now) { !ReminderParsers.ContainerKind.FORGE.owns(it) }) {
            buffs.firstOrNull { it.id == reminder.id }?.fired(now)
            ReminderSchedule.announce(reminder)
        }
    }

    @GsmCommand
    internal fun command(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("remind", "reminds you after a time like 30m, 1h30m or 2d")
        .then(literal("list", "lists your reminders").executes(::listReminders))
        .then(literal("clear", "removes your reminders").executes { context ->
            updateCustom(context, "cleared your reminders", ReminderBook::clearCustom)
        })
        .then(argument("time", ReminderDurationArgument)
            .then(argument("text", StringArgumentType.greedyString()).executes { context ->
                val millis = ReminderDurationArgument.get(context, "time")
                val text = StringArgumentType.getString(context, "text").trim()
                if (text.isEmpty()) {
                    context.source.sendError(ClientFeedback.chatError("use /gsm remind <time like 1h30m> <text>"))
                    return@executes 0
                }
                if (!enabled) {
                    context.source.sendError(ClientFeedback.chatError("turn on reminders first"))
                    return@executes 0
                }
                val now = System.currentTimeMillis()
                val dueAt = ReminderParsers.deadlineAfter(now, millis)
                if (dueAt == null) {
                    context.source.sendError(ClientFeedback.chatError("reminder time is too far away"))
                    return@executes 0
                }
                updateCustom(context, "reminding you in ${ReminderParsers.formatRemaining(millis)}") { book ->
                    book.schedule(Reminder("${ReminderBook.CUSTOM_PREFIX}$now", text, dueAt))
                }
            }))

    private fun updateCustom(context: CommandContext<FabricClientCommandSource>, message: String, change: (ReminderBook) -> Unit): Int {
        val file = ReminderSchedule.account()
        if (file == null) {
            context.source.sendError(ClientFeedback.chatError("couldnt read reminders"))
            return 0
        }
        val previous = file.book.all()
        change(file.book)
        if (!file.save()) {
            file.book.load(previous)
            context.source.sendError(ClientFeedback.chatError("couldnt save reminders"))
            return 0
        }
        context.source.sendFeedback(ClientFeedback.chatMessage(message))
        return 1
    }

    private fun listReminders(context: CommandContext<FabricClientCommandSource>): Int {
        val account = ReminderSchedule.account()
        if (account == null) {
            context.source.sendError(ClientFeedback.chatError("couldnt read reminders"))
            return 0
        }
        val now = System.currentTimeMillis()
        val pending = listOfNotNull(account, ReminderSchedule.profile).flatMap { it.book.all() }.sortedBy(Reminder::dueAt)
        if (pending.isEmpty()) {
            context.source.sendFeedback(ClientFeedback.chatMessage("no reminders"))
            return 1
        }
        for (reminder in pending) {
            context.source.sendFeedback(ClientFeedback.chatMessage("${ReminderParsers.formatRemaining(reminder.dueAt - now)}, ${reminder.label}"))
        }
        return 1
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

    override fun <S> listSuggestions(context: CommandContext<S>, builder: SuggestionsBuilder): CompletableFuture<Suggestions> =
        SharedSuggestionProvider.suggest(examples, builder)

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

    fun due(now: Long, owned: (Reminder) -> Boolean): List<Reminder> =
        pending.values.filter { it.dueAt <= now && owned(it) }

    fun takeDue(now: Long, owned: (Reminder) -> Boolean): List<Reminder> {
        val due = due(now, owned)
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

    fun reset() {
        scheduledDeadline = null
        firedDeadline = null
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

    enum class ContainerKind(val idPrefix: String) {
        FORGE("forge:"), STONKS("stonks:");

        fun owns(reminder: Reminder): Boolean = reminder.id.startsWith(idPrefix)
    }

    data class SlotText(val name: String, val lore: List<String>)

    private val durationToken = Regex(
        """(\d+)\s*(years?|y|days?|d|hours?|h|minutes?|m|seconds?|s)(?![a-z])""", RegexOption.IGNORE_CASE,
    )
    private val commandDurationText = Regex("""(?:\d+[dhms])++""", RegexOption.IGNORE_CASE)
    private val godPotion = Regex("""God Potion(?::| active!)\s*(.+)""")
    private val stonksEnds = Regex("""Auction ends in:?\s*(.+)""")
    private val timeWarp = Regex("""TIME WARP! You have successfully warped time for your (.+?)!""")
    private const val COOKIE_HEADER = "Cookie Buff"
    private const val COOKIE_INACTIVE = "Not active!"
    private const val FORGE_TITLE = "The Forge"
    private const val FORGE_REMAINING = "Time Remaining:"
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
            clean == STONKS_TITLE -> ContainerKind.STONKS
            else -> null
        }
    }

    fun forgeReadyLabel(item: String): String = "forge ready: $item"

    fun containerReminders(kind: ContainerKind, slots: List<SlotText>, now: Long): List<Reminder> = when (kind) {
        ContainerKind.FORGE -> slots.mapIndexedNotNull { index, slot ->
            if (slot.name.isBlank()) return@mapIndexedNotNull null
            val dueAt = forgeDueAt(slot.lore, now) ?: return@mapIndexedNotNull null
            Reminder("${kind.idPrefix}$index", forgeReadyLabel(slot.name), dueAt)
        }
        ContainerKind.STONKS -> listOfNotNull(
            slots.getOrNull(STONKS_BID_SLOT)?.lore?.firstNotNullOfOrNull { stonksEnds.find(it)?.groupValues?.get(1) }
                ?.let(::duration)?.let { deadlineAfter(now, it) }?.let { Reminder(STONKS_ID, "stonks auction ended", it) },
        )
    }

    private fun forgeDueAt(lore: List<String>, now: Long): Long? {
        val remainingLine = lore.firstOrNull { it.startsWith(FORGE_REMAINING, ignoreCase = true) }
        if (remainingLine != null) {
            val value = remainingLine.substring(FORGE_REMAINING.length).trim()
            duration(value)?.let { return deadlineAfter(now, it) }
            if (isForgeReadyText(value)) return now
        }
        return if (lore.any { isForgeReadyLine(it.trim()) }) now else null
    }

    private fun isForgeReadyText(text: String): Boolean =
        text.equals("Ready!", ignoreCase = true) ||
            text.equals("Ready", ignoreCase = true) ||
            text.equals("Done!", ignoreCase = true) ||
            text.equals("Done", ignoreCase = true) ||
            text.equals("Completed!", ignoreCase = true) ||
            text.equals("Completed", ignoreCase = true)

    private fun isForgeReadyLine(line: String): Boolean =
        isForgeReadyText(line) ||
            line.equals("Click to claim!", ignoreCase = true) ||
            line.equals("Click to collect!", ignoreCase = true)

    fun cloakReminder(line: String, now: Long): Reminder? {
        val boost = timeWarp.matchEntire(stripFormatting(line).trim())?.groupValues?.get(1)?.lowercase() ?: return null
        return Reminder("$CLOAK_PREFIX$boost", "enchanted cloak ready: $boost", now + CLOAK_COOLDOWN_MS)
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
