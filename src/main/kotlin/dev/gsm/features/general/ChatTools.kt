package dev.gsm.features.general

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.mixin.ChatComponentAccess
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.InputUtil
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.ChatComponent
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.multiplayer.chat.GuiMessage
import net.minecraft.network.chat.Component
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.WeakHashMap
import kotlin.math.ceil
import kotlin.math.floor

internal object ChatTools : Feature("chat_tools", "chat tools", "copy, peek, search and timestamps", Category.CHAT) {
    private val copyOnRightClick = group("copy") { toggle("copy_right_click", "right click to copy", true) }
    private val copyKey = group("copy") { keybind("copy_key", "copy hovered message key") }
    private val peekKey = group("peek") { keybind("peek_key", "peek chat key") }
    private val searchKey = group("search") { keybind("search_key", "open chat search key") }
    private val timestamps = group("timestamps") { toggle("timestamps", "show timestamps") }
    private val timestampFormat = group("timestamps") {
        dropdown("timestamp_format", "format", TimestampFormat.entries.map(TimestampFormat::label), TimestampFormat.H24.label)
    }
    private val timestampSeconds = group("timestamps") { toggle("timestamp_seconds", "show seconds") }
    private val historyLines = group("history") { slider("history_lines", "chat history lines", VANILLA_HISTORY.toDouble(), 100.0..2000.0) }
    private val keepOnDisconnect = group("history") { toggle("keep_on_disconnect", "keep chat when you leave a server") }
    private val skipCommandConfirm = group("clicks") {
        toggle("skip_command_confirm", "skip command confirm").describedAs("clicked chat commands run without the vanilla prompt")
    }

    internal val history = ChatHistory(HISTORY_SIZE)
    private val stacker = ChatStacker(STACK_WINDOW_MS)
    private val rawText = WeakHashMap<Component, String>()
    private var lastAdded: GuiMessage? = null
    private var peekKeyName = ""
    private var peekKeyCode = InputConstants.UNKNOWN.value

    init {
        action("open_search", "open chat search") { openSearch() }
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
                screen == null && InputUtil.matchesKey(searchKey.value, event.key) -> {
                    openSearch()
                    event.consume()
                }
            }
        }
        ScreenEvents.AFTER_INIT.register { client, screen, _, _ ->
            if (screen !is ChatScreen) return@register
            ScreenMouseEvents.allowMouseClick(screen).register { _, click ->
                if (!enabled || !copyOnRightClick.value || click.button() != InputConstants.MOUSE_BUTTON_RIGHT) return@register true
                if (ChatNameMenu.claims(click.x(), click.y(), click.button())) return@register true
                !copyAt(click.x(), click.y(), client.window.guiScaledHeight)
            }
        }
        ClientCommandRegistrationCallback.EVENT.register { dispatcher, _ ->
            dispatcher.register(literal("gsm").then(searchCommand()))
        }
    }

    override fun onDisable() {
        history.clear()
        stacker.reset()
        lastAdded = null
    }

    private fun searchCommand(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("chatsearch").executes { context ->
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
        val restyled = restyle(contents, plain)
        if (enabled) history.add(LocalTime.now(), restyled)
        val shown = stackAndStamp(chat, restyled, plain)
        if (shown !== contents) rawText[shown] = plain
        ChatTabs.onMessage(plain, shown)
        return shown
    }

    private fun restyle(contents: Component, plain: String): Component {
        val clean = stripFormatting(plain)
        val highlights = ChatMentions.onMessage(clean)
        val edits = PlayerChatFormat.edits(clean)
        if (highlights.isEmpty() && edits.isEmpty()) return contents
        val line = StyledLine.of(contents)
        if (line.text != clean) return contents
        ChatMentions.highlight(line, highlights)
        PlayerChatFormatLogic.apply(line, edits)
        return line.toComponent()
    }

    private fun stackAndStamp(chat: ChatComponentAccess, contents: Component, plain: String): Component {
        val stacking = ChatUtils.stacksDuplicates
        if (!stacking && !(enabled && timestamps.value)) return contents
        var shown = contents
        if (stacking) {
            val top = chat.`gsm$getAllMessages`().firstOrNull()
            val count = stacker.next(plain, nowMs(), top != null && top === lastAdded)
            if (count > 1) {
                chat.`gsm$getAllMessages`().removeFirst()
                chat.`gsm$refreshTrimmedMessages`()
                shown = contents.copy().append(Component.literal(" (x$count)").withStyle(ChatFormatting.GRAY))
            }
        } else {
            stacker.reset()
        }
        if (enabled && timestamps.value) {
            val stamp = timestampFormatter().format(LocalTime.now())
            shown = Component.literal("[$stamp] ").withStyle(ChatFormatting.DARK_GRAY).append(shown)
        }
        return shown
    }

    @JvmStatic
    fun historyLength(vanillaLength: Int): Int = if (enabled) historyLines.value.toInt() else vanillaLength

    @JvmStatic
    fun keepsChatOnDisconnect(): Boolean = enabled && keepOnDisconnect.value

    @JvmStatic
    fun skipsCommandConfirmation(): Boolean = enabled && skipCommandConfirm.value

    @JvmStatic
    fun afterAdd(chat: ChatComponentAccess) {
        lastAdded = chat.`gsm$getAllMessages`().firstOrNull()
    }

    @JvmStatic
    fun peeking(): Boolean {
        if (!enabled || peekKey.value.isEmpty()) return false
        val client = Minecraft.getInstance()
        if (client.gui.screen() != null) return false
        if (peekKeyName != peekKey.value) {
            peekKeyName = peekKey.value
            peekKeyCode = keyboardCode(peekKeyName)
        }
        if (peekKeyCode == InputConstants.UNKNOWN.value) return false
        //? if >=26.3 {
        /*return InputConstants.isKeyDown(peekKeyCode)
        *///?} else {
        return InputConstants.isKeyDown(client.window, peekKeyCode)
        //?}
    }

    private fun keyboardCode(name: String): Int = try {
        val key = InputConstants.getKey(name)
        //? if >=26.3 {
        /*val keyboard = InputConstants.Type.KEYBOARD
        *///?} else {
        val keyboard = InputConstants.Type.KEYSYM
        //?}
        if (key.type == keyboard) key.value else InputConstants.UNKNOWN.value
    } catch (_: IllegalArgumentException) {
        InputConstants.UNKNOWN.value
    }

    private fun copyAt(mouseX: Double, mouseY: Double, guiHeight: Int): Boolean {
        val line = lineAt(mouseX, mouseY, guiHeight) ?: return false
        copy(originalText(line.parent()))
        return true
    }

    internal fun lineAt(mouseX: Double, mouseY: Double, guiHeight: Int): GuiMessage.Line? {
        val client = Minecraft.getInstance()
        val chat = client.gui.hud.chat
        val access = chat as ChatComponentAccess
        val options = client.options
        val index = ChatLineLocator.lineIndex(
            mouseX, mouseY, guiHeight, options.chatScale().get(), options.chatLineSpacing().get(),
            ChatComponent.getWidth(options.chatWidth().get()), chat.linesPerPage,
        ) ?: return null
        return access.`gsm$getTrimmedMessages`().getOrNull(index + access.`gsm$getChatScrollbarPos`())
    }

    internal fun originalText(message: GuiMessage): String = rawText[message.content()] ?: message.content().string

    internal fun copy(text: String) {
        Minecraft.getInstance().keyboardHandler.clipboard = text
        PopupManager.toast("copied message", text.take(COPY_PREVIEW_LENGTH), tag = "chat_tools:copy")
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
    private const val VANILLA_HISTORY = 100
    private const val STACK_WINDOW_MS = 60_000L
    private const val COPY_PREVIEW_LENGTH = 60
}

internal object ChatLineLocator {
    private const val LINE_HEIGHT = 9.0
    private const val BOTTOM_MARGIN = 40
    const val LEFT_PADDING = 4.0
    private const val RIGHT_PADDING = 8.0

    fun lineIndex(
        mouseX: Double, mouseY: Double, guiHeight: Int, scale: Double, lineSpacing: Double, chatWidth: Int, linesPerPage: Int,
    ): Int? {
        if (scale <= 0.0) return null
        val entryHeight = (LINE_HEIGHT * (lineSpacing + 1.0)).toInt()
        if (entryHeight <= 0) return null
        val chatBottom = floor((guiHeight - BOTTOM_MARGIN) / scale)
        val x = mouseX / scale - LEFT_PADDING
        val maxWidth = ceil(chatWidth / scale)
        if (x < -LEFT_PADDING || x > maxWidth + RIGHT_PADDING) return null
        val y = mouseY / scale
        if (y >= chatBottom) return null
        val index = floor((chatBottom - y) / entryHeight).toInt()
        return index.takeIf { it in 0 until linesPerPage }
    }
}

internal class ChatStacker(private val windowMs: Long) {
    private var previous: String? = null
    private var previousAt = 0L
    private var count = 0

    fun next(plain: String, now: Long, previousStillLatest: Boolean): Int {
        count = if (plain == previous && previousStillLatest && now - previousAt <= windowMs && plain.isNotBlank()) count + 1 else 1
        previous = plain
        previousAt = now
        return count
    }

    fun reset() {
        previous = null
        count = 0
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

    fun search(query: String): List<Entry> {
        val terms = query.trim().split(' ').filter(String::isNotEmpty)
        if (terms.isEmpty()) return entries.toList()
        return entries.filter { entry -> terms.all { entry.plain.contains(it, ignoreCase = true) } }
    }

    fun clear() = entries.clear()
}
