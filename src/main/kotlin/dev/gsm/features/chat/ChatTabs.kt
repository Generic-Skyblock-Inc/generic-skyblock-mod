package dev.gsm.features.chat

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.inventory.ContainerSearch
import dev.gsm.mixin.ChatComponentAccess
import dev.gsm.mixin.ChatScreenAccess
import dev.gsm.ui.GsmUiBridge
import dev.gsm.ui.skija.HudIcons
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.ui.skija.roundedOutline
import dev.gsm.ui.skija.toUiIcon
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.InputUtil
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.Gui
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.multiplayer.chat.GuiMessage
import net.minecraft.network.chat.Component
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.WeakHashMap

@GsmFeature
internal object ChatTabs : Feature("chat_tabs", "Chat Tabs", "customizable tabs above chat", Category.CHAT) {
    private val logger = LoggerFactory.getLogger(ChatTabs::class.java)
    val store by lazy { ChatTabsStore(GsmPaths.default.let { paths -> paths.resolveFile(paths.chatTabsFile) }) }

    val routeMessages = toggle("route_messages", "Send to the Open Tab")
        .describedAs("routes typed messages to the active tabs channel")
    val followChatChannel = toggle("follow_chat_channel", "Follow /chat Channel")
        .describedAs("switches tab on /chat p, g, o, coop or a")
    val allIgnoresOtherTabs = toggle("all_ignores_other_tabs", "All Tab Ignores Other Tabs", true)
        .describedAs("messages in another tab dont add unread to all")
    val hideOnCommand = toggle("hide_on_command", "Hide While Typing Commands", true)
    val showEditButton = toggle("show_edit_button", "Show Edit Button on Bar", true)
    val tabCyclesTabs = toggle("tab_cycles_tabs", "Tab Cycles Chat Tabs", true)
        .describedAs("tab or shift tab switches tabs when chat input is empty")
    val nextTabKey = keybind("next_tab_key", "Next Chat Tab Key")
    val prevTabKey = keybind("prev_tab_key", "Previous Chat Tab Key")

    val style = group("Appearance") {
        dropdown("style", "Tab Style", ChatTabStyle.entries.map(ChatTabStyle::label), ChatTabStyle.UNDERLINE.label)
    }
    val stripBackground = group("Appearance") { toggle("strip_background", "Strip Background") }
    val showIcons = group("Appearance") { toggle("show_icons", "Show Icons", true) }
    val unreadStyle = group("Appearance") {
        dropdown("unread_style", "Unread Indicator", ChatUnreadStyle.entries.map(ChatUnreadStyle::label), ChatUnreadStyle.BADGE.label)
    }
    val textShadow = group("Appearance") { toggle("text_shadow", "Text Shadow", true) }
    val tabHeight = group("Appearance") { stepper("tab_height", "Tab Height", 14.0, 11.0..20.0, 1.0) }
    val tabPadding = group("Appearance") { stepper("tab_padding", "Horizontal Padding", 6.0, 3.0..12.0, 1.0) }
    val tabGap = group("Appearance") { stepper("tab_gap", "Tab Spacing", 2.0, 0.0..8.0, 1.0) }
    val cornerRadius = group("Appearance") {
        stepper("corner_radius", "Corner Radius", 3.0, 0.0..8.0, 1.0, visibleWhen = { tabStyle() !in squareOrRoundStyles })
    }
    val xOffset = group("Appearance") { stepper("x_offset", "Horizontal Offset", 2.0, 0.0..40.0, 1.0) }
    val yOffset = group("Appearance") { stepper("y_offset", "Bottom Offset", 15.0, 0.0..30.0, 1.0) }

    val backgroundColor = group("Colors") { color("background_color", "Tab Background", 0x8C101216.toInt()) }
    val hoverColor = group("Colors") { color("hover_color", "Hovered Background", 0xB820242D.toInt()) }
    val selectedColor = group("Colors") {
        color("selected_color", "Selected Background", 0xDC262B36.toInt(), visibleWhen = { tabStyle() !in accentFilledStyles })
    }
    val accentColor = group("Colors") { color("accent_color", "Accent Color", 0xFF4A8CF7.toInt()) }
    val borderColor = group("Colors") { color("border_color", "Border Color", 0x38FFFFFF) }
    val textColor = group("Colors") { color("text_color", "Text Color", 0xFFB8BDC7.toInt()) }
    val selectedTextColor = group("Colors") { color("selected_text_color", "Selected Text Color", 0xFFFFFFFF.toInt()) }
    val unreadColor = group("Colors") {
        color("unread_color", "Unread Color", 0xFFFFD166.toInt(), visibleWhen = {
            ChatUnreadStyle.parse(unreadStyle.value) != ChatUnreadStyle.HIDDEN
        })
    }
    val stripColor = group("Colors") {
        color("strip_color", "Strip Background Color", 0x780A0C0F, visibleWhen = { stripBackground.value })
    }

    private val squareOrRoundStyles = setOf(ChatTabStyle.VANILLA, ChatTabStyle.PILL)
    private val accentFilledStyles = setOf(ChatTabStyle.SOLID, ChatTabStyle.OUTLINED)
    private val state = ChatTabState()
    private val classified = WeakHashMap<Component, ClassifiedChatMessage>()
    private val recentSenders = ArrayDeque<String>()
    private var loaded: List<ChatTabDefinition>? = null
    private var compiledAll: List<CompiledChatTab> = emptyList()
    private var compiledVisible: List<CompiledChatTab> = emptyList()
    private var stripScroll = 0

    init {
        action("edit_tabs", "Edit Chat Tabs") { Minecraft.getInstance().schedule { GsmUiBridge.openChatTabs() } }
        ClientSendMessageEvents.ALLOW_CHAT.register { message -> !routeTyped(message) }
        ClientSendMessageEvents.COMMAND.register { command ->
            if (!enabled || !followChatChannel.value) return@register
            val visible = visibleTabs().map(CompiledChatTab::definition)
            ChatTabsLogic.tabIdForChatCommand(command, visible)?.let(::selectById)
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            classified.clear()
            state.reset(visibleTabs().firstOrNull()?.id ?: ChatTabsCodec.ALL_TAB_ID)
            stripScroll = 0
        }
        GsmMod.events.subscribe<KeyPressEvent>(enabledCheck = { enabled }) { event ->
            if (event.consumed || ContainerSearch.screenTakesText()) return@subscribe
            val screen = Minecraft.getInstance().gui.screen()
            val chat = screen as? ChatScreen
            if (screen != null && (chat == null || !InputUtil.isMouse(event.key))) return@subscribe
            when {
                InputUtil.matchesKey(nextTabKey.value, event.key) && cycleTab(1, chat) -> event.consume()
                InputUtil.matchesKey(prevTabKey.value, event.key) && cycleTab(-1, chat) -> event.consume()
            }
        }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is ChatScreen) return@register
            ScreenEvents.afterExtract(screen).register { _, graphics, mouseX, mouseY, _ -> render(screen, graphics, mouseX, mouseY) }
            ScreenMouseEvents.allowMouseClick(screen).register { _, click -> handleClick(screen, click.x(), click.y(), click.button()) }
            ScreenMouseEvents.allowMouseScroll(screen).register { _, x, y, _, dy -> !handleScroll(screen, x, y, dy) }
            ScreenKeyboardEvents.allowKeyPress(screen).register { _, key ->
                if (!enabled) return@register true
                if (tabCyclesTabs.value && key.key() == InputConstants.KEY_TAB &&
                    (screen as ChatScreenAccess).`gsm$getInput`()?.value.orEmpty().isEmpty()
                ) {
                    if (cycleTab(if (key.hasShiftDown()) -1 else 1, screen)) return@register false
                }
                if (InputUtil.matchesKey(nextTabKey.value, key) && cycleTab(1, screen)) return@register false
                if (InputUtil.matchesKey(prevTabKey.value, key) && cycleTab(-1, screen)) return@register false
                true
            }
            if (state.ensureValid(visibleTabs())) refreshChat()
        }
    }

    @GsmCommand
    internal fun tabsCommand(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("tabs", "opens the chat tab editor").executes { context ->
        context.source.client.schedule { GsmUiBridge.openChatTabs() }
        1
    }

    override fun onEnable() {
        if (loaded != null && state.ensureValid(compiledVisible)) refreshChat()
    }

    override fun onDisable() {
        classified.clear()
        val firstId = compiledVisible.firstOrNull()?.id ?: ChatTabsCodec.ALL_TAB_ID
        val changed = state.activeId != firstId
        state.reset(firstId)
        stripScroll = 0
        if (changed) refreshChat()
    }

    fun recentPlayers(): List<String> = recentSenders.toList()

    private fun tabStyle(): ChatTabStyle = ChatTabStyle.parse(style.value)

    fun applyAppearance(preset: ChatTabAppearance) {
        style.value = preset.style.label
        stripBackground.value = preset.stripBackground
        showIcons.value = preset.showIcons
        unreadStyle.value = preset.unreadStyle.label
        textShadow.value = preset.textShadow
        tabHeight.value = preset.tabHeight.toDouble()
        tabPadding.value = preset.tabPadding.toDouble()
        tabGap.value = preset.tabGap.toDouble()
        cornerRadius.value = preset.cornerRadius.toDouble()
        backgroundColor.value = preset.backgroundColor
        hoverColor.value = preset.hoverColor
        selectedColor.value = preset.selectedColor
        accentColor.value = preset.accentColor
        borderColor.value = preset.borderColor
        textColor.value = preset.textColor
        selectedTextColor.value = preset.selectedTextColor
        unreadColor.value = preset.unreadColor
        stripColor.value = preset.stripColor
    }

    fun appearance(): ChatTabAppearance = ChatTabAppearance(
        style = ChatTabStyle.parse(style.value),
        stripBackground = stripBackground.value,
        showIcons = showIcons.value,
        unreadStyle = ChatUnreadStyle.parse(unreadStyle.value),
        textShadow = textShadow.value,
        tabHeight = tabHeight.value.toInt(),
        tabPadding = tabPadding.value.toInt(),
        tabGap = tabGap.value.toInt(),
        cornerRadius = cornerRadius.value.toInt(),
        xOffset = xOffset.value.toInt(),
        yOffset = yOffset.value.toInt(),
        backgroundColor = backgroundColor.value,
        hoverColor = hoverColor.value,
        selectedColor = selectedColor.value,
        accentColor = accentColor.value,
        borderColor = borderColor.value,
        textColor = textColor.value,
        selectedTextColor = selectedTextColor.value,
        unreadColor = unreadColor.value,
        stripColor = stripColor.value,
        showEditButton = showEditButton.value,
    )

    fun resetAppearance() {
        style.reset()
        stripBackground.reset()
        showIcons.reset()
        unreadStyle.reset()
        textShadow.reset()
        tabHeight.reset()
        tabPadding.reset()
        tabGap.reset()
        cornerRadius.reset()
        xOffset.reset()
        yOffset.reset()
        backgroundColor.reset()
        hoverColor.reset()
        selectedColor.reset()
        accentColor.reset()
        borderColor.reset()
        textColor.reset()
        selectedTextColor.reset()
        unreadColor.reset()
        stripColor.reset()
        showEditButton.reset()
    }

    fun tabs(): List<ChatTabDefinition> {
        ensureLoaded()
        return loaded.orEmpty()
    }

    fun load(): List<ChatTabDefinition> = store.load().also(::applyLoaded)

    fun save(next: List<ChatTabDefinition>) {
        val cleaned = ChatTabsCodec.normalize(next).ifEmpty { ChatTabsCodec.defaultTabs() }
        store.save(cleaned)
        applyLoaded(cleaned)
        refreshChat()
    }

    fun reloadTabs() {
        loaded = null
        compiledAll = emptyList()
        compiledVisible = emptyList()
        if (state.ensureValid(visibleTabs())) refreshChat()
    }

    fun unreadCount(id: String): Int = state.unread(id)

    private fun ensureLoaded() {
        if (loaded != null) return
        val tabs = try {
            store.load()
        } catch (error: IOException) {
            logger.warn("Could not read chat tabs", error)
            ChatTabsCodec.defaultTabs()
        } catch (error: IllegalArgumentException) {
            logger.warn("Chat tabs were corrupt, using defaults", error)
            ChatTabsCodec.defaultTabs()
        }
        applyLoaded(tabs)
    }

    private fun applyLoaded(tabs: List<ChatTabDefinition>) {
        val cleaned = ChatTabsCodec.normalize(tabs).ifEmpty { ChatTabsCodec.defaultTabs() }
        loaded = cleaned
        compiledAll = cleaned.map(::CompiledChatTab)
        compiledVisible = compiledAll.filter { it.definition.enabled }.ifEmpty { compiledAll.take(1) }
        state.ensureValid(compiledVisible)
    }

    private fun visibleTabs(): List<CompiledChatTab> {
        ensureLoaded()
        return compiledVisible
    }

    private fun activeTab(): CompiledChatTab? {
        val visible = visibleTabs()
        return visible.firstOrNull { it.id == state.activeId } ?: visible.firstOrNull()
    }

    fun onMessage(plain: String, shown: Component) {
        if (!enabled) return
        val info = ChatTabsLogic.classify(plain)
        classified[shown] = info
        info.player?.let(::recordRecentPlayer)
        if (ChatSource.PRIVATE in info.sources) state.receiveWhisper(plain, hasPrivateDraft())
        state.received(info, visibleTabs(), allIgnoresOtherTabs.value)
    }

    private fun recordRecentPlayer(name: String) {
        if (!ChatTabsCodec.isValidPlayerName(name)) return
        recentSenders.removeAll { it.equals(name, ignoreCase = true) }
        recentSenders.addFirst(name)
        while (recentSenders.size > MAX_RECENT_PLAYERS) recentSenders.removeLast()
    }

    private fun hasPrivateDraft(): Boolean {
        if (!routeMessages.value) return false
        val active = activeTab()?.definition ?: return false
        if (!ChatTabsLogic.requiresPrivatePartner(active)) return false
        val screen = Minecraft.getInstance().gui.screen() as? ChatScreen ?: return false
        return (screen as ChatScreenAccess).`gsm$getInput`()?.value?.isNotBlank() == true
    }

    @JvmStatic
    fun visible(message: GuiMessage): Boolean {
        if (!enabled) return true
        val active = activeTab() ?: return true
        if (active.definition.matchAll && active.excludes.isEmpty()) return true
        val content = message.content()
        val info = classified[content] ?: ChatTabsLogic.classify(ChatTools.originalText(message))
        return active.matches(info)
    }

    private fun routeTyped(message: String): Boolean {
        if (!enabled || !routeMessages.value) return false
        val client = Minecraft.getInstance()
        if (client.gui.screen() !is ChatScreen) return false
        val active = activeTab()?.definition ?: return false
        val command = ChatTabsLogic.routedCommand(active, message, state.privatePartner)
        if (command == null) {
            if (!ChatTabsLogic.requiresPrivatePartner(active) || message.isBlank() || message.startsWith("/")) return false
            ClientFeedback.sendActionbar("no private chat recipient")
            return true
        }
        val connection = client.connection ?: return false
        connection.sendCommand(command)
        return true
    }

    fun selectById(id: String) {
        val visible = visibleTabs()
        if (visible.none { it.id == id }) return
        val changed = state.select(id)
        if (changed) refreshChat()
    }

    fun cycleTab(delta: Int, screen: ChatScreen? = null): Boolean {
        val visible = visibleTabs()
        if (visible.size < 2) return false
        val index = visible.indexOfFirst { it.id == state.activeId }.let { if (it < 0) 0 else it }
        val next = visible[Math.floorMod(index + delta, visible.size)]
        selectById(next.id)
        if (screen != null) geometry(screen, Minecraft.getInstance().font, focusActive = true)
        return true
    }

    private fun refreshChat() {
        val client: Minecraft? = Minecraft.getInstance()
        val gui: Gui? = client?.gui
        val chat = gui?.hud?.chat as? ChatComponentAccess ?: return
        chat.`gsm$refreshTrimmedMessages`()
    }

    fun claims(screen: ChatScreen, x: Double, y: Double): Boolean {
        if (!showsStrip(screen)) return false
        val geo = geometry(screen, Minecraft.getInstance().font)
        if (y < geo.top || y >= geo.top + geo.height) return false
        val xi = x.toInt()
        if (geo.editBox != null && xi in geo.editBox) return true
        if (xi < geo.viewportLeft || xi >= geo.viewportRight) return false
        return geo.ranges.any { (xi + geo.scroll) in it }
    }

    private fun showsStrip(screen: ChatScreen): Boolean =
        enabled && (!hideOnCommand.value || (screen as ChatScreenAccess).`gsm$getInput`()?.value?.startsWith("/") != true)

    private data class StripGeometry(
        val appearance: ChatTabAppearance,
        val screenWidth: Int,
        val screenHeight: Int,
        val top: Int,
        val height: Int,
        val viewportLeft: Int,
        val viewportRight: Int,
        val tabs: List<CompiledChatTab>,
        val ranges: List<IntRange>,
        val scroll: Int,
        val editBox: IntRange?,
    )

    private fun geometry(screen: ChatScreen, font: Font, focusActive: Boolean = false): StripGeometry {
        val look = appearance()
        val tabs = visibleTabs()
        val window = Minecraft.getInstance().window
        val screenWidth = screen.width.takeIf { it > 0 } ?: window.guiScaledWidth
        val screenHeight = screen.height.takeIf { it > 0 } ?: window.guiScaledHeight
        val height = look.tabHeight
        val top = (screenHeight - look.yOffset - height).coerceAtLeast(2)
        val editWidth = if (look.showEditButton) height else 0
        val editGap = if (look.showEditButton) look.tabGap + 2 else 0
        val viewportLeft = look.xOffset
        val maxRight = (screenWidth - 4).coerceAtLeast(viewportLeft + 20)
        val viewportRight = (maxRight - editWidth - editGap).coerceAtLeast(viewportLeft)
        val widths = tabs.map { tabWidth(it.definition, state.unread(it.id), look, font) }
        val ranges = ChatTabsLogic.layout(widths, viewportLeft, look.tabGap)
        val activeIndex = if (focusActive) tabs.indexOfFirst { it.id == state.activeId }.takeIf { it >= 0 } else null
        stripScroll = ChatTabsLogic.clampScroll(ranges, viewportLeft, viewportRight - viewportLeft, stripScroll, activeIndex)
        val contentRight = ranges.lastOrNull()?.let { it.last + 1 - stripScroll } ?: viewportLeft
        val editX = minOf(contentRight + editGap, maxRight - editWidth).coerceAtLeast(viewportLeft)
        val editBox = if (look.showEditButton && editX + editWidth <= screenWidth) editX until editX + editWidth else null
        return StripGeometry(look, screenWidth, screenHeight, top, height, viewportLeft, viewportRight, tabs, ranges, stripScroll, editBox)
    }

    private fun handleClick(screen: ChatScreen, x: Double, y: Double, button: Int): Boolean {
        if (!showsStrip(screen) || ChatNameMenu.isOpen) return true
        val geo = geometry(screen, Minecraft.getInstance().font)
        if (y < geo.top || y >= geo.top + geo.height) return true
        val xi = x.toInt()
        if (button == InputConstants.MOUSE_BUTTON_LEFT && geo.editBox != null && xi in geo.editBox) {
            GsmUiBridge.openChatTabs(state.activeId)
            return false
        }
        if (xi < geo.viewportLeft || xi >= geo.viewportRight) return true
        val hit = geo.tabs.zip(geo.ranges).firstOrNull { (_, range) -> (xi + geo.scroll) in range }?.first ?: return true
        if (button == InputConstants.MOUSE_BUTTON_LEFT) {
            selectById(hit.id)
            geometry(screen, Minecraft.getInstance().font, focusActive = true)
            return false
        }
        if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
            GsmUiBridge.openChatTabs(hit.id)
            return false
        }
        return true
    }

    private fun handleScroll(screen: ChatScreen, x: Double, y: Double, dy: Double): Boolean {
        if (!showsStrip(screen) || dy == 0.0) return false
        val geo = geometry(screen, Minecraft.getInstance().font)
        if (y < geo.top || y >= geo.top + geo.height || x < geo.viewportLeft || x >= geo.viewportRight) return false
        val contentWidth = geo.ranges.lastOrNull()?.let { it.last + 1 - geo.viewportLeft } ?: 0
        val maxScroll = (contentWidth - (geo.viewportRight - geo.viewportLeft)).coerceAtLeast(0)
        if (maxScroll == 0) return false
        stripScroll = (stripScroll - (dy * 24.0).toInt()).coerceIn(0, maxScroll)
        return true
    }

    private fun render(screen: ChatScreen, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        if (!showsStrip(screen)) return
        val font = Minecraft.getInstance().font
        val geo = geometry(screen, font)
        val look = geo.appearance
        val radius = effectiveRadius(look)
        graphics.nextStratum()

        if (look.stripBackground && geo.ranges.isNotEmpty()) {
            val stripRight = minOf(geo.viewportRight, geo.ranges.last().last + 1 - geo.scroll)
            val barRight = geo.editBox?.let { it.last + 1 } ?: stripRight
            val pad = 2
            graphics.roundedFill(
                (geo.viewportLeft - pad).coerceAtLeast(0),
                (geo.top - pad).coerceAtLeast(0),
                (barRight + pad).coerceAtMost(geo.screenWidth),
                (geo.top + geo.height + pad).coerceAtMost(geo.screenHeight),
                look.stripColor,
                radius,
            )
        }

        val inStripY = mouseY in geo.top until geo.top + geo.height
        if (geo.viewportRight > geo.viewportLeft) {
            graphics.enableScissor(geo.viewportLeft, geo.top - 1, geo.viewportRight, geo.top + geo.height + 1)
            try {
                for ((tab, rawRange) in geo.tabs.zip(geo.ranges)) {
                    val left = rawRange.first - geo.scroll
                    val right = rawRange.last + 1 - geo.scroll
                    if (right <= geo.viewportLeft || left >= geo.viewportRight) continue
                    val selected = tab.id == state.activeId
                    val hovered = inStripY && mouseX in maxOf(left, geo.viewportLeft) until minOf(right, geo.viewportRight)
                    drawTab(graphics, font, tab.definition, state.unread(tab.id), left, geo.top, right - left, geo.height, selected, hovered, look)
                }
            } finally {
                graphics.disableScissor()
            }
        }

        geo.editBox?.let { box ->
            val left = box.first
            val right = box.last + 1
            val hovered = inStripY && mouseX in box
            val bg = if (hovered) look.hoverColor else look.backgroundColor
            graphics.roundedFill(left, geo.top, right, geo.top + geo.height, bg, radius)
            if (look.borderColor ushr 24 != 0 && (hovered || !look.stripBackground)) {
                graphics.roundedOutline(left, geo.top, right - left, geo.height, look.borderColor, radius)
            }
            val iconSize = (geo.height - 5).coerceIn(7, 11)
            val iconColor = if (hovered) look.selectedTextColor else look.textColor
            HudIcons.draw(graphics, UiIcon.SETTINGS, left + (right - left - iconSize) / 2, geo.top + (geo.height - iconSize) / 2, iconSize, iconColor)
        }

        if (routeMessages.value) {
            val active = activeTab()?.definition
            val routeText = active?.let { ChatTabsLogic.routePreview(it, state.privatePartner) }
            if (routeText != null) {
                val hint = "→ $routeText"
                val hintW = font.width(hint) + 8
                val afterBar = (geo.editBox?.let { it.last + 1 }
                    ?: geo.ranges.lastOrNull()?.let { minOf(geo.viewportRight, it.last + 1 - geo.scroll) }
                    ?: geo.viewportLeft) + 4
                if (afterBar + hintW <= geo.screenWidth - 4) {
                    graphics.roundedFill(afterBar, geo.top, afterBar + hintW, geo.top + geo.height, look.backgroundColor, radius)
                    val textY = geo.top + (geo.height - font.lineHeight) / 2 + 1
                    graphics.text(font, hint, afterBar + 4, textY, look.textColor, look.textShadow)
                }
            }
        }
    }

    private fun drawTab(
        graphics: GuiGraphicsExtractor,
        font: Font,
        tab: ChatTabDefinition,
        unread: Int,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        selected: Boolean,
        hovered: Boolean,
        look: ChatTabAppearance,
    ) {
        val accent = tab.accentColor ?: look.accentColor
        val radius = effectiveRadius(look)
        val hasBorder = look.borderColor ushr 24 != 0

        val fill = when (look.style) {
            ChatTabStyle.SOLID -> when {
                selected -> accent
                hovered -> look.hoverColor
                else -> look.backgroundColor
            }
            ChatTabStyle.OUTLINED -> when {
                selected -> ColorUtil.withAlpha(accent, 0x3A)
                hovered -> look.hoverColor
                else -> look.backgroundColor
            }
            ChatTabStyle.UNDERLINE, ChatTabStyle.TOP_ACCENT -> when {
                selected -> look.selectedColor
                hovered -> look.hoverColor
                look.stripBackground -> 0
                else -> look.backgroundColor
            }
            ChatTabStyle.PILL, ChatTabStyle.VANILLA -> when {
                selected -> look.selectedColor
                hovered -> look.hoverColor
                else -> look.backgroundColor
            }
        }

        if (fill ushr 24 != 0) {
            graphics.roundedFill(x, y, x + width, y + height, fill, radius)
        }

        val outline = when (look.style) {
            ChatTabStyle.PILL -> when {
                selected -> accent
                hasBorder -> look.borderColor
                else -> 0
            }
            ChatTabStyle.OUTLINED -> when {
                selected -> accent
                hovered -> ColorUtil.withAlpha(accent, 0x90)
                hasBorder -> look.borderColor
                else -> 0x38FFFFFF
            }
            ChatTabStyle.UNDERLINE, ChatTabStyle.TOP_ACCENT -> if (!look.stripBackground && hasBorder && !selected) look.borderColor else 0
            ChatTabStyle.SOLID -> if (!selected && hasBorder) look.borderColor else 0
            ChatTabStyle.VANILLA -> if (hasBorder && !selected) look.borderColor else 0
        }
        if (outline ushr 24 != 0) {
            graphics.roundedOutline(x, y, width, height, outline, radius)
        }

        if (selected || (hovered && (look.style == ChatTabStyle.UNDERLINE || look.style == ChatTabStyle.TOP_ACCENT))) {
            val barColor = if (selected) accent else ColorUtil.withAlpha(accent, 0x70)
            val inset = if (look.style == ChatTabStyle.VANILLA) 0 else minOf(radius.toInt(), width / 4).coerceAtLeast(1)
            when (look.style) {
                ChatTabStyle.UNDERLINE -> graphics.fill(x + inset, y + height - 2, x + width - inset, y + height, barColor)
                ChatTabStyle.TOP_ACCENT -> graphics.fill(x + inset, y, x + width - inset, y + 2, barColor)
                ChatTabStyle.VANILLA -> if (selected) graphics.fill(x, y + height - 1, x + width, y + height, barColor)
                else -> Unit
            }
        }

        val labelColor = when {
            tab.textColor != null -> tab.textColor
            selected && look.style == ChatTabStyle.SOLID -> UiTheme.inkOn(accent)
            selected -> look.selectedTextColor
            else -> look.textColor
        }
        val iconColor = when {
            selected && look.style == ChatTabStyle.SOLID -> labelColor
            tab.accentColor != null -> tab.accentColor
            selected && (look.style == ChatTabStyle.UNDERLINE || look.style == ChatTabStyle.TOP_ACCENT || look.style == ChatTabStyle.OUTLINED) -> accent
            else -> labelColor
        }

        var cursorX = x + look.tabPadding
        val uiIcon = if (look.showIcons) tab.icon.toUiIcon() else null
        if (uiIcon != null) {
            val iconSize = iconSize(height)
            HudIcons.draw(graphics, uiIcon, cursorX, y + (height - iconSize) / 2, iconSize, iconColor)
            cursorX += iconSize + ICON_GAP
        }

        val textY = y + (height - font.lineHeight) / 2 + 1
        graphics.text(font, tab.name, cursorX, textY, labelColor, look.textShadow)
        cursorX += font.width(tab.name)

        if (unread > 0) {
            val unreadText = formatUnread(unread)
            when (look.unreadStyle) {
                ChatUnreadStyle.BADGE -> {
                    val badgeW = font.width(unreadText) + BADGE_PAD * 2
                    val badgeH = minOf(height - 3, font.lineHeight + 1).coerceAtLeast(9)
                    val bx = cursorX + UNREAD_GAP
                    val by = y + (height - badgeH) / 2
                    graphics.roundedFill(bx, by, bx + badgeW, by + badgeH, look.unreadColor, badgeH / 2f)
                    graphics.text(font, unreadText, bx + BADGE_PAD, by + (badgeH - font.lineHeight) / 2 + 1, UiTheme.inkOn(look.unreadColor), false)
                }
                ChatUnreadStyle.NUMBER -> {
                    graphics.text(font, unreadText, cursorX + UNREAD_GAP, textY, look.unreadColor, look.textShadow)
                }
                ChatUnreadStyle.DOT -> {
                    val dot = 4
                    val dx = cursorX + UNREAD_GAP
                    val dy = y + (height - dot) / 2
                    graphics.roundedFill(dx, dy, dx + dot, dy + dot, look.unreadColor, dot / 2f)
                }
                ChatUnreadStyle.HIDDEN -> Unit
            }
        }
    }

    private fun tabWidth(tab: ChatTabDefinition, unread: Int, look: ChatTabAppearance, font: Font): Int {
        var width = look.tabPadding * 2 + font.width(tab.name)
        if (look.showIcons && tab.icon != ChatTabIcon.NONE) {
            width += iconSize(look.tabHeight) + ICON_GAP
        }
        if (unread > 0) {
            val unreadText = formatUnread(unread)
            width += when (look.unreadStyle) {
                ChatUnreadStyle.BADGE -> UNREAD_GAP + font.width(unreadText) + BADGE_PAD * 2
                ChatUnreadStyle.NUMBER -> UNREAD_GAP + font.width(unreadText)
                ChatUnreadStyle.DOT -> UNREAD_GAP + 4
                ChatUnreadStyle.HIDDEN -> 0
            }
        }
        return width
    }

    internal fun effectiveRadius(look: ChatTabAppearance): Float = when (look.style) {
        ChatTabStyle.VANILLA -> 0f
        ChatTabStyle.PILL -> look.tabHeight / 2f
        else -> look.cornerRadius.toFloat().coerceAtMost(look.tabHeight / 2f)
    }

    internal fun formatUnread(count: Int): String = if (count > 99) "99+" else count.toString()

    internal fun iconSize(height: Int): Int = (height - 5).coerceIn(7, 11)

    private const val ICON_GAP = 3
    private const val UNREAD_GAP = 4
    private const val BADGE_PAD = 3
    private const val MAX_RECENT_PLAYERS = 12
}
