package dev.gsm.features.general

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.mixin.ChatComponentAccess
import dev.gsm.mixin.ChatScreenAccess
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.ClientFeedback
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.multiplayer.chat.GuiMessage
import net.minecraft.network.chat.Component
import java.util.WeakHashMap

@GsmFeature
internal object ChatTabs : Feature("chat_tabs", "Chat Tabs", "party, guild, co-op, private and skyblock tabs above chat", Category.CHAT) {
    private val shownTabs = multiSelect("tabs", "Tabs", ChatTab.selectable.map(ChatTab::label), ChatTab.selectable.mapTo(mutableSetOf(), ChatTab::label))
    private val routeMessages = toggle("route_messages", "Send to the Open Tab")
        .describedAs("routes party, guild, co-op and private chat")
    private val followChatChannel = toggle("follow_chat_channel", "Follow /chat Channel")
    private val state = ChatTabState()
    private val channels = WeakHashMap<Component, ChatChannel>()

    init {
        ClientSendMessageEvents.ALLOW_CHAT.register { message -> !routeTyped(message) }
        ClientSendMessageEvents.COMMAND.register { command ->
            if (enabled && followChatChannel.value) ChatTabsLogic.tabForChatCommand(command)?.let(::select)
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            channels.clear()
            state.reset()
        }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is ChatScreen) return@register
            if (!isShown(state.active)) select(ChatTab.ALL)
            ScreenEvents.afterExtract(screen).register { _, graphics, mouseX, mouseY, _ -> render(screen, graphics, mouseX, mouseY) }
            ScreenMouseEvents.allowMouseClick(screen).register { _, click ->
                if (click.button() != InputConstants.MOUSE_BUTTON_LEFT || ChatNameMenu.isOpen) return@register true
                val tab = tabAt(screen, click.x(), click.y()) ?: return@register true
                select(tab)
                false
            }
        }
    }

    override fun onDisable() {
        channels.clear()
        if (state.active != ChatTab.ALL) select(ChatTab.ALL)
        state.reset()
    }

    fun onMessage(plain: String, shown: Component) {
        if (!enabled) return
        val channel = ChatTabsLogic.classify(plain)
        channels[shown] = channel
        if (channel == ChatChannel.PRIVATE) state.receiveWhisper(plain, hasPrivateDraft())
        state.received(channel)
    }

    private fun hasPrivateDraft(): Boolean {
        if (!routeMessages.value || state.active != ChatTab.PRIVATE || !isShown(ChatTab.PRIVATE)) return false
        val screen = Minecraft.getInstance().gui.screen() as? ChatScreen ?: return false
        return (screen as ChatScreenAccess).`gsm$getInput`().value.isNotBlank()
    }

    @JvmStatic
    fun visible(message: GuiMessage): Boolean {
        if (!enabled || state.active == ChatTab.ALL || !isShown(state.active)) return true
        val content = message.content()
        val channel = channels[content] ?: ChatTabsLogic.classify(content.string)
        return channel in state.active.channels
    }

    private fun routeTyped(message: String): Boolean {
        if (!enabled || !routeMessages.value || !isShown(state.active)) return false
        val client = Minecraft.getInstance()
        if (client.gui.screen() !is ChatScreen) return false
        val command = ChatTabsLogic.routedCommand(state.active, message, state.privatePartner)
        if (command == null) {
            if (state.active != ChatTab.PRIVATE || message.isBlank() || message.startsWith("/")) return false
            ClientFeedback.sendActionbar("no private chat recipient")
            return true
        }
        val connection = client.connection ?: return false
        connection.sendCommand(command)
        return true
    }

    private fun select(tab: ChatTab) {
        if (!isShown(tab)) return
        if (!state.select(tab)) return
        (Minecraft.getInstance().gui.hud.chat as ChatComponentAccess).`gsm$refreshTrimmedMessages`()
    }

    private fun isShown(tab: ChatTab): Boolean = tab == ChatTab.ALL || tab.label in shownTabs.value

    private fun tabs(): List<ChatTab> = ChatTab.entries.filter(::isShown)

    private fun showsStrip(screen: ChatScreen): Boolean =
        enabled && !(screen as ChatScreenAccess).`gsm$getInput`().value.startsWith("/")

    private fun layout(): List<Pair<ChatTab, IntRange>> {
        val font = Minecraft.getInstance().font
        val tabs = tabs()
        val ranges = ChatTabsLogic.layout(tabs.map { font.width(label(it)) + PADDING * 2 }, START_X, GAP)
        return tabs.zip(ranges)
    }

    private fun stripTop(screen: ChatScreen): Int = screen.height - INPUT_OFFSET - TAB_HEIGHT

    private fun tabAt(screen: ChatScreen, x: Double, y: Double): ChatTab? {
        if (!showsStrip(screen)) return null
        val top = stripTop(screen)
        if (y < top || y >= top + TAB_HEIGHT) return null
        return layout().firstOrNull { (_, range) -> x.toInt() in range }?.first
    }

    private fun render(screen: ChatScreen, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        if (!showsStrip(screen)) return
        val font = Minecraft.getInstance().font
        val top = stripTop(screen)
        for ((tab, range) in layout()) {
            val selected = tab == state.active
            val hovered = mouseY in top until top + TAB_HEIGHT && mouseX in range
            val background = when {
                selected -> SELECTED_BACKGROUND
                hovered -> HOVERED_BACKGROUND
                else -> BACKGROUND
            }
            graphics.roundedFill(range.first, top, range.last + 1, top + TAB_HEIGHT, background, RoundedBoxes.CONTROL_RADIUS)
            val textColor = if (selected) SELECTED_TEXT else TEXT
            graphics.text(font, tab.label, range.first + PADDING, top + 2, textColor, false)
            val unread = state.unread(tab)
            if (unread > 0) graphics.text(font, " $unread", range.first + PADDING + font.width(tab.label), top + 2, UNREAD_TEXT, false)
        }
    }

    private fun label(tab: ChatTab): String = state.unread(tab).let { if (it > 0) "${tab.label} $it" else tab.label }

    private const val TAB_HEIGHT = 12
    private const val INPUT_OFFSET = 15
    private const val START_X = 2
    private const val GAP = 2
    private const val PADDING = 4
    private const val BACKGROUND = 0x80000000.toInt()
    private const val HOVERED_BACKGROUND = 0xA0303030.toInt()
    private const val SELECTED_BACKGROUND = 0xC0404040.toInt()
    private const val TEXT = 0xFFAAAAAA.toInt()
    private const val SELECTED_TEXT = 0xFFFFFFFF.toInt()
    private const val UNREAD_TEXT = 0xFFFFFF55.toInt()
}

internal enum class ChatChannel { PARTY, GUILD, COOP, PRIVATE, PUBLIC, SKYBLOCK }

internal enum class ChatTab(val label: String, val channels: Set<ChatChannel>) {
    ALL("all", ChatChannel.entries.toSet()),
    PARTY("party", setOf(ChatChannel.PARTY)),
    GUILD("guild", setOf(ChatChannel.GUILD)),
    COOP("co-op", setOf(ChatChannel.COOP)),
    PRIVATE("private", setOf(ChatChannel.PRIVATE)),
    SKYBLOCK("skyblock", setOf(ChatChannel.SKYBLOCK));

    companion object {
        val selectable = entries - ALL
    }
}

internal class ChatTabState {
    var active = ChatTab.ALL
        private set
    var privatePartner: String? = null
        private set
    private val unread = mutableMapOf<ChatTab, Int>()

    fun select(tab: ChatTab): Boolean {
        unread.remove(tab)
        if (tab == active) return false
        active = tab
        return true
    }

    fun received(channel: ChatChannel) {
        for (tab in ChatTab.entries) {
            if (tab != active && channel in tab.channels) unread.merge(tab, 1, Int::plus)
        }
    }

    fun unread(tab: ChatTab): Int = unread[tab] ?: 0

    fun receiveWhisper(line: String, hasDraft: Boolean) {
        ChatTabsLogic.privatePartner(line, ignoreIncoming = hasDraft)?.let { privatePartner = it }
    }

    fun reset() {
        active = ChatTab.ALL
        privatePartner = null
        unread.clear()
    }
}

internal object ChatTabsLogic {
    private val partyChat = Regex("""^Party(?: Finder)? > """)
    private val partyNotice = Regex(
        """^(?:You have joined .+ party!|You left the party\.|The party was disbanded.*|You are not (?:currently )?in a party.*|""" +
            """You have been kicked from the party.*|Party (?:Leader|Moderators|Members)\b.*|.+ (?:joined|left) the party\.|""" +
            """.+ invited .+ to the party!.*|.+ has disbanded the party!|.+ has been removed from the party\.|.+ has (?:promoted|demoted) .+)$""",
    )
    private val guildChat = Regex("""^(?:Guild|Officer) > """)
    private val privateMessage = Regex("""^(?!From stash: )(?:From|To) (?:\[[^]]+] )?\w{1,16}: """)
    private val coopChat = Regex("""^Co-op > """)

    fun classify(raw: String): ChatChannel {
        val line = stripFormatting(raw).trim()
        return when {
            guildChat.containsMatchIn(line) -> ChatChannel.GUILD
            partyChat.containsMatchIn(line) -> ChatChannel.PARTY
            privateMessage.containsMatchIn(line) -> ChatChannel.PRIVATE
            coopChat.containsMatchIn(line) -> ChatChannel.COOP
            ChatRulesLogic.publicChatBody(line) != null -> ChatChannel.PUBLIC
            partyNotice.matches(line) -> ChatChannel.PARTY
            else -> ChatChannel.SKYBLOCK
        }
    }

    private val privateCounterpart = Regex("""^(?:From|To) (?:\[[^]]+] )?(\w{1,16}): """)
    private val chatChannelCommand = Regex("""^chat\s+(\S+)\s*$""", RegexOption.IGNORE_CASE)

    fun privatePartner(raw: String, ignoreIncoming: Boolean = false): String? {
        val line = stripFormatting(raw).trim()
        if (line.startsWith("From stash: ") || ignoreIncoming && line.startsWith("From ")) return null
        return privateCounterpart.find(line)?.groupValues?.get(1)
    }

    fun routedCommand(tab: ChatTab, message: String, partner: String?): String? {
        if (message.isBlank() || message.startsWith("/")) return null
        return when (tab) {
            ChatTab.PARTY -> "pc $message"
            ChatTab.GUILD -> "gc $message"
            ChatTab.COOP -> "cc $message"
            ChatTab.PRIVATE -> partner?.let { "msg $it $message" }
            ChatTab.ALL, ChatTab.SKYBLOCK -> null
        }
    }

    fun tabForChatCommand(command: String): ChatTab? {
        val channel = chatChannelCommand.find(command.trim())?.groupValues?.get(1)?.lowercase() ?: return null
        return when (channel) {
            "a", "all" -> ChatTab.ALL
            "p", "party" -> ChatTab.PARTY
            "g", "guild", "o", "officer" -> ChatTab.GUILD
            "co", "coop", "skyblock-coop" -> ChatTab.COOP
            else -> null
        }
    }

    fun layout(widths: List<Int>, startX: Int, gap: Int): List<IntRange> {
        var x = startX
        return widths.map { width ->
            val range = x until x + width
            x += width + gap
            range
        }
    }
}
