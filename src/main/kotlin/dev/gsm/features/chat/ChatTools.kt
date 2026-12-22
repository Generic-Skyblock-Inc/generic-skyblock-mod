package dev.gsm.features.chat

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.event.ChatDecorateEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.mixin.ChatComponentAccess
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.InputUtil
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.ChatComponent
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.multiplayer.chat.GuiMessage
import net.minecraft.client.multiplayer.chat.GuiMessageSource
import net.minecraft.network.chat.Component
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.WeakHashMap
import kotlin.math.ceil
import kotlin.math.floor

@GsmFeature
internal object ChatTools : Feature(
    "chat_tools", "Chat Tools", "copy, peek, scroll, search, timestamps, fade in and image previews", Category.CHAT,
) {
    private val copyOnRightClick = group("Copy") { toggle("copy_right_click", "Right Click to Copy", true) }
        .describedAs("hold shift while copying to keep color codes")
    private val copyOnCtrlClick = group("Copy") { toggle("copy_ctrl_click", "Ctrl+Click to Copy", true) }
    private val copyKey = group("Copy") { keybind("copy_key", "Copy Hovered Message Key") }
    val peekKey = group("Peek") { keybind("peek_key", "Peek Chat Key") }
    val peekScroll = group("Peek") { toggle("peek_scroll", "Scroll While Peeking", true) }
        .describedAs("scroll wheel scrolls chat while you hold the peek key")
    val smoothScroll = group("Scrolling") { toggle("smooth_scroll", "Smooth Scrolling") }
    private val searchKey = group("Search") { keybind("search_key", "Open Chat Search Key") }
    val timestamps = group("Timestamps") { toggle("timestamps", "Show Timestamps") }
    private val timestampFormat = group("Timestamps") {
        dropdown("timestamp_format", "Format", TimestampFormat.entries.map(TimestampFormat::label), TimestampFormat.H24.label, timestamps::value)
    }
    private val timestampSeconds = group("Timestamps") { toggle("timestamp_seconds", "Show Seconds", visibleWhen = timestamps::value) }
    private val historyLines = group("History") { slider("history_lines", "Chat History Lines", VANILLA_HISTORY.toDouble(), 100.0..2000.0) }
    private val keepOnDisconnect = group("History") { toggle("keep_on_disconnect", "Keep Chat When You Leave a Server") }
    private val keepSent = group("History") { toggle("keep_sent_messages", "Keep Sent Messages After Restart") }
        .describedAs("up arrow history per account, logins and codes are left out")
    private val fadeIn = group("Fade In") { toggle("fade_in", "Fade In New Messages") }
    private val fadeTime = group("Fade In") { slider("fade_time", "Fade Time (ms)", 200.0, 50.0..1000.0, fadeIn::value) }
    private val imagePreview = group("Image Preview") {
        toggle("image_preview", "Image Link Preview").describedAs("hover an image link in chat to see it")
    }
    private val imageHosts = group("Image Preview") {
        text("image_hosts", "Allowed Hosts", ChatImagePreviewLogic.DEFAULT_HOSTS, imagePreview::value)
            .describedAs("comma separated, only these get fetched")
    }
    internal val history = ChatHistory(HISTORY_SIZE)
    private val fadeClock = ChatFadeClock()
    private val recentStacker = RecentChatStacker<GuiMessage>(STACK_WINDOW_MS, STACK_SEARCH_DEPTH)
    private val originals = WeakHashMap<Component, Original>()

    private class Original(val plain: String, val message: Component)

    init {
        action("open_search", "Open Chat Search") { openSearch() }
        GsmMod.events.subscribe<KeyPressEvent>(priority = 10, enabledCheck = { enabled }) { event ->
            val client = Minecraft.getInstance()
            val screen = client.gui.screen()
            when {
                screen is ChatScreen && InputUtil.matchesKey(copyKey.value, event.key) -> {
                    val window = client.window
                    val x = client.mouseHandler.getScaledXPos(window)
                    val y = client.mouseHandler.getScaledYPos(window)
                    if (copyAt(x, y, window.guiScaledHeight)) event.consumeWithText()
                }
                screen == null && !event.consumed && InputUtil.matchesKey(searchKey.value, event.key) -> {
                    openSearch()
                    event.consume()
                }
            }
        }
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled }) { event ->
            ChatScroll.tick(event.client)
            SentMessages.sync()
        }
        ClientLifecycleEvents.CLIENT_STARTED.register { client -> SentMessages.launched(client.gui.hud.chat) }
        ScreenEvents.AFTER_INIT.register { client, screen, _, _ ->
            if (screen !is ChatScreen) return@register
            ScreenEvents.afterExtract(screen).register { _, graphics, mouseX, mouseY, _ ->
                if (enabled && imagePreview.value) ChatImagePreview.render(client, graphics, mouseX, mouseY, imageHosts.value)
            }
            ScreenMouseEvents.allowMouseClick(screen).register { _, click ->
                if (!enabled) return@register true
                val rightClickCopy = copyOnRightClick.value && click.button() == InputConstants.MOUSE_BUTTON_RIGHT
                val ctrlLeftCopy = copyOnCtrlClick.value && click.button() == InputConstants.MOUSE_BUTTON_LEFT && click.hasControlDown()
                if (!rightClickCopy && !ctrlLeftCopy) return@register true
                if (ChatNameMenu.claims(click.x(), click.y(), click.button()) || ChatTabs.claims(screen, click.x(), click.y())) return@register true
                !copyAt(click.x(), click.y(), client.window.guiScaledHeight)
            }
        }
    }

    override fun onDisable() {
        history.clear()
        recentStacker.reset()
        fadeClock.clear()
        ChatImagePreview.clear()
        ChatScroll.endPeekScroll(Minecraft.getInstance())
        SentMessages.sync()
    }

    @GsmCommand
    internal fun searchCommand(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("chatsearch", "opens chat search").executes { context ->
        context.source.client.schedule(::openSearch)
        1
    }

    private fun openSearch() {
        val gui = Minecraft.getInstance().gui
        gui.setScreen(ChatSearchScreen(gui.screen()))
    }

    @JvmStatic
    fun decorate(chat: ChatComponentAccess, contents: Component): Component {
        val plain = contents.string
        val clean = stripFormatting(plain)
        val mentioned = ChatRules.mention(clean)
        var restyled = restyle(contents, clean, mentioned)
        if (GsmMod.events.hasSubscribers<ChatDecorateEvent>()) {
            val event = ChatDecorateEvent(clean, restyled)
            GsmMod.events.post(event)
            restyled = event.component
        }
        if (enabled) history.add(LocalTime.now(), restyled)
        ChatLogs.record(restyled)
        val shown = stackAndStamp(chat, restyled, plain)
        if (shown !== contents) originals[shown] = Original(plain, contents)
        if (mentioned.isNotEmpty()) ChatRules.tint(shown)
        ChatTabs.onMessage(plain, shown)
        return shown
    }

    private fun restyle(contents: Component, clean: String, highlights: List<IntRange>): Component {
        val edits = PlayerChatFormat.edits(clean)
        if (highlights.isEmpty() && edits.isEmpty()) return contents
        val line = StyledLine.of(contents)
        if (line.text != clean) return contents
        ChatRules.highlight(line, highlights)
        PlayerChatFormatLogic.apply(line, edits)
        return line.toComponent()
    }

    private fun stackAndStamp(chat: ChatComponentAccess, contents: Component, plain: String): Component {
        val stacking = ChatFilter.stacksRepeats
        if (!stacking && !(enabled && timestamps.value)) {
            recentStacker.reset()
            return contents
        }
        var shown = contents
        if (stacking) {
            val all = chat.`gsm$getAllMessages`()
            val match = recentStacker.next(plain, nowMs(), all, ChatFilter.stacksConsecutiveOnly)
            if (match != null) {
                all.removeAt(match.index)
                chat.`gsm$refreshTrimmedMessages`()
                shown = withCount(contents, match.count)
            }
        } else {
            recentStacker.reset()
        }
        if (enabled && timestamps.value) shown = stamped(LocalTime.now(), shown)
        return shown
    }

    private fun withCount(contents: Component, count: Int): Component {
        if (count <= 1) return contents
        return Component.empty().append(contents).append(Component.literal(" (x$count)").withStyle(ChatFormatting.GRAY))
    }

    private fun stamped(time: LocalTime, contents: Component): Component {
        val stamp = Component.literal("[${timestampFormatter().format(time)}] ").withStyle(ChatFormatting.DARK_GRAY)
        return Component.empty().append(stamp).append(contents)
    }

    fun restore(oldestFirst: List<ChatLogEntry>) {
        val chat = Minecraft.getInstance().gui.hud.chat as ChatComponentAccess
        val stacked = if (ChatFilter.stacksRepeats) {
            ChatStacker.collapse(oldestFirst, STACK_WINDOW_MS, ChatLogEntry::plain) { it.time.toEpochMilli() }
        } else {
            oldestFirst.map { it to 1 }
        }
        val zone = ZoneId.systemDefault()
        val restored = stacked.asReversed().map { (entry, count) ->
            val time = LocalTime.ofInstant(entry.time, zone)
            val counted = withCount(entry.message, count)
            val shown = if (enabled && timestamps.value) stamped(time, counted) else counted
            if (enabled) history.addOldest(time, entry.message)
            if (shown !== entry.message) originals[shown] = Original(entry.plain, entry.message)
            GuiMessage(RESTORED_ADDED_TIME, shown, null, GuiMessageSource.SYSTEM_SERVER, null)
        }
        val all = chat.`gsm$getAllMessages`()
        all.addAll(restored)
        val capacity = historyLength(VANILLA_HISTORY)
        while (all.size > capacity) all.removeLast()
        chat.`gsm$refreshTrimmedMessages`()
    }

    @JvmStatic
    fun historyLength(vanillaLength: Int): Int = if (enabled) historyLines.value.toInt() else vanillaLength

    @JvmStatic
    fun keepsChatOnDisconnect(): Boolean = enabled && keepOnDisconnect.value

    @JvmStatic
    fun afterAdd(chat: ChatComponentAccess) {
        recentStacker.attach(chat.`gsm$getAllMessages`().firstOrNull())
    }

    @JvmStatic
    fun fadeAdded(message: GuiMessage) {
        if (enabled && fadeIn.value) fadeClock.added(message, nowMs(), fadeTime.value.toLong())
    }

    fun keepsSentMessages(): Boolean = enabled && keepSent.value

    @JvmStatic
    fun fadeAlpha(alpha: Float, message: GuiMessage): Float {
        if (!enabled || !fadeIn.value) return alpha
        return alpha * fadeClock.opacity(message, nowMs(), fadeTime.value.toLong())
    }

    @JvmStatic
    fun peeking(): Boolean {
        if (!enabled || peekKey.value.isEmpty()) return false
        if (Minecraft.getInstance().gui.screen() != null) return false
        return InputUtil.isHeld(peekKey.value)
    }

    private fun copyAt(mouseX: Double, mouseY: Double, guiHeight: Int): Boolean {
        val line = lineAt(mouseX, mouseY, guiHeight) ?: return false
        copy(originalMessage(line.parent()))
        return true
    }

    internal fun lineAt(mouseX: Double, mouseY: Double, guiHeight: Int): GuiMessage.Line? {
        val client = Minecraft.getInstance()
        val chat = client.gui.hud.chat
        val access = chat as ChatComponentAccess
        val options = client.options
        val index = ChatLineLocator.lineIndex(
            mouseX, mouseY, guiHeight, options.chatScale().get(), options.chatLineSpacing().get(),
            ChatComponent.getWidth(options.chatWidth().get()), chat.linesPerPage, ChatScroll.fraction(),
        ) ?: return null
        return access.`gsm$getTrimmedMessages`().getOrNull(index + ChatScroll.renderedLine(access.`gsm$getChatScrollbarPos`()))
    }

    internal fun originalText(message: GuiMessage): String = originals[message.content()]?.plain ?: message.content().string

    internal fun originalMessage(message: GuiMessage): Component = originals[message.content()]?.message ?: message.content()

    internal fun copy(message: Component) {
        val client = Minecraft.getInstance()
        val line = StyledLine.of(message)
        client.keyboardHandler.clipboard = if (client.hasShiftDown()) line.toColorCodes() else line.text
        PopupManager.toast("copied message", line.text.take(COPY_PREVIEW_LENGTH), tag = "chat_tools:copy")
    }

    private fun timestampFormatter(): DateTimeFormatter {
        val format = TimestampFormat.entries.first { it.label == timestampFormat.value }
        return if (timestampSeconds.value) format.withSeconds else format.withoutSeconds
    }

    private enum class TimestampFormat(val label: String, pattern: String, secondsPattern: String) {
        H24("24h", "HH:mm", "HH:mm:ss"),
        H12("12h", "h:mm a", "h:mm:ss a");

        val withoutSeconds: DateTimeFormatter = DateTimeFormatter.ofPattern(pattern)
        val withSeconds: DateTimeFormatter = DateTimeFormatter.ofPattern(secondsPattern)
    }

    private const val HISTORY_SIZE = 1000
    private const val RESTORED_ADDED_TIME = Int.MIN_VALUE / 2
    const val VANILLA_HISTORY = 100
    private const val STACK_WINDOW_MS = 60_000L
    private const val STACK_SEARCH_DEPTH = 50
    private const val COPY_PREVIEW_LENGTH = 60
}

internal object ChatLineLocator {
    private const val LINE_HEIGHT = 9.0
    const val BOTTOM_MARGIN = 40
    const val LEFT_PADDING = 4.0
    private const val RIGHT_PADDING = 8.0

    fun entryHeight(lineSpacing: Double): Int = (LINE_HEIGHT * (lineSpacing + 1.0)).toInt()

    fun lineIndex(
        mouseX: Double, mouseY: Double, guiHeight: Int, scale: Double, lineSpacing: Double, chatWidth: Int, linesPerPage: Int,
        scrolledPart: Double = 0.0,
    ): Int? {
        if (scale <= 0.0) return null
        val entryHeight = entryHeight(lineSpacing)
        if (entryHeight <= 0) return null
        val chatBottom = floor((guiHeight - BOTTOM_MARGIN) / scale)
        val x = mouseX / scale - LEFT_PADDING
        val maxWidth = ceil(chatWidth / scale)
        if (x < -LEFT_PADDING || x > maxWidth + RIGHT_PADDING) return null
        val y = mouseY / scale
        if (y >= chatBottom) return null
        val row = (chatBottom - y) / entryHeight
        return if (row < linesPerPage) floor(row + scrolledPart).toInt() else null
    }
}

internal class ChatFadeClock {
    private class Entry(val key: Any, val addedAt: Long)

    private val recent = ArrayDeque<Entry>()

    fun added(key: Any, now: Long, durationMs: Long) {
        dropExpired(now, durationMs)
        recent.addFirst(Entry(key, now))
    }

    fun opacity(key: Any, now: Long, durationMs: Long): Float {
        dropExpired(now, durationMs)
        val entry = recent.firstOrNull { it.key === key } ?: return FULL
        return ((now - entry.addedAt).toFloat() / durationMs).coerceIn(HIDDEN, FULL)
    }

    fun clear() = recent.clear()

    private fun dropExpired(now: Long, durationMs: Long) {
        while (recent.isNotEmpty() && now - recent.last().addedAt >= durationMs) recent.removeLast()
    }

    private companion object {
        const val HIDDEN = 0f
        const val FULL = 1f
    }
}

private val separatorLine = Regex("""[\s\-=_~▬─━═]*""")

internal fun isChatSeparator(plain: String): Boolean = separatorLine.matches(stripFormatting(plain))

internal class ChatStacker(private val windowMs: Long) {
    private var previous: String? = null
    private var previousAt = 0L
    private var count = 0

    fun next(plain: String, now: Long, previousStillLatest: Boolean): Int {
        count = if (plain == previous && previousStillLatest && now - previousAt <= windowMs && !isChatSeparator(plain)) count + 1 else 1
        previous = plain
        previousAt = now
        return count
    }

    fun reset() {
        previous = null
        count = 0
    }

    companion object {
        fun <T> collapse(oldestFirst: List<T>, windowMs: Long, plain: (T) -> String, atMs: (T) -> Long): List<Pair<T, Int>> {
            val stacker = ChatStacker(windowMs)
            val collapsed = ArrayList<Pair<T, Int>>()
            for (item in oldestFirst) {
                val count = stacker.next(plain(item), atMs(item), previousStillLatest = true)
                if (count > 1) collapsed.removeLast()
                collapsed += item to count
            }
            return collapsed
        }
    }
}

internal class RecentChatStacker<T : Any>(private val windowMs: Long, private val maxRecent: Int) {
    data class Match(val index: Int, val count: Int)

    private class Entry<T : Any>(val plain: String, val atMs: Long, val count: Int, var token: T? = null)

    private val recent = ArrayDeque<Entry<T>>()
    private var pending: Entry<T>? = null

    fun next(plain: String, now: Long, messages: List<T>, consecutiveOnly: Boolean = false): Match? {
        pending = null
        if (isChatSeparator(plain)) return null
        val limit = minOf(messages.size, maxRecent)
        var matchedEntry: Entry<T>? = null
        var matchedIndex = -1
        val iterator = recent.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (now - entry.atMs > windowMs) {
                iterator.remove()
                continue
            }
            val token = entry.token
            val index = if (token == null) -1 else indexOfIdentity(messages, limit, token)
            if (index < 0) {
                iterator.remove()
                continue
            }
            if (matchedEntry == null && entry.plain == plain && (index == 0 || !consecutiveOnly)) {
                matchedEntry = entry
                matchedIndex = index
            }
        }
        if (matchedEntry != null) {
            recent.remove(matchedEntry)
            val nextCount = matchedEntry.count + 1
            pending = Entry(plain, now, nextCount)
            return Match(matchedIndex, nextCount)
        }
        pending = Entry(plain, now, 1)
        return null
    }

    fun attach(token: T?) {
        val entry = pending ?: return
        pending = null
        if (token == null) return
        entry.token = token
        recent.addFirst(entry)
        while (recent.size > maxRecent) recent.removeLast()
    }

    fun reset() {
        recent.clear()
        pending = null
    }

    private fun indexOfIdentity(messages: List<T>, limit: Int, target: T): Int {
        for (index in 0 until limit) {
            if (messages[index] === target) return index
        }
        return -1
    }
}

internal class ChatHistory(private val capacity: Int) {
    data class Entry(val time: LocalTime, val message: Component, val plain: String)

    private val entries = ArrayDeque<Entry>()

    val size: Int get() = entries.size

    fun add(time: LocalTime, message: Component) {
        entries.addFirst(Entry(time, message, message.string))
        while (entries.size > capacity) entries.removeLast()
    }

    fun addOldest(time: LocalTime, message: Component) {
        if (entries.size < capacity) entries.addLast(Entry(time, message, message.string))
    }

    fun search(query: String): List<Entry> {
        val terms = query.trim().split(' ').filter(String::isNotEmpty)
        if (terms.isEmpty()) return entries.toList()
        return entries.filter { entry -> terms.all { entry.plain.contains(it, ignoreCase = true) } }
    }

    fun clear() = entries.clear()
}
