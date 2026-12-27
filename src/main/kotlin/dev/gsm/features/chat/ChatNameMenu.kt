package dev.gsm.features.chat

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.general.profileviewer.ProfileNames
import dev.gsm.ui.popup.PopupManager
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.events.GuiEventListener
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.multiplayer.chat.GuiMessage
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.util.FormattedCharSequence
import kotlin.math.floor

@GsmFeature
internal object ChatNameMenu : Feature(
    "chat_name_menu", "Chat Name Actions", "right click a name in chat for player actions", Category.CHAT,
) {
    private val rightClick = toggle("right_click", "Open with Right Click", true)
    private val menuKey = keybind("menu_key", "Open Menu Key")
    private val shownActions = multiSelect(
        "actions", "Actions", NameAction.entries.map(NameAction::label), NameAction.entries.mapTo(mutableSetOf(), NameAction::label),
    )
    private var menu: OpenMenu? = null

    val isOpen: Boolean get() = menu != null

    init {
        GsmMod.events.subscribe<KeyPressEvent>(priority = 11, enabledCheck = { enabled }) { event ->
            val client = Minecraft.getInstance()
            if (event.consumed || client.gui.screen() !is ChatScreen) return@subscribe
            if (menu != null) {
                if (InputUtil.isMouse(event.key)) return@subscribe
                event.consumeWithText()
                handleKey(event.key)
                return@subscribe
            }
            if (!InputUtil.matchesKey(menuKey.value, event.key)) return@subscribe
            val window = client.window
            if (open(client.mouseHandler.getScaledXPos(window), client.mouseHandler.getScaledYPos(window))) event.consumeWithText()
        }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen !is ChatScreen) return@register
            menu = null
            ScreenEvents.afterExtract(screen).register { _, graphics, mouseX, mouseY, _ -> render(graphics, mouseX, mouseY) }
            ScreenMouseEvents.allowMouseClick(screen).register { _, click -> !mouseClicked(click.x(), click.y(), click.button()) }
            ScreenKeyboardEvents.allowKeyPress(screen).register { _, key -> !handleKey(key) }
            ScreenKeyboardEvents.allowCharType(screen).register { _, _ -> menu == null }
            ScreenEvents.remove(screen).register { menu = null }
        }
    }

    override fun onDisable() {
        dismiss()
    }

    fun claims(mouseX: Double, mouseY: Double, button: Int): Boolean =
        menu != null || (opensOnClick(button) && targetAt(mouseX, mouseY) != null)

    private fun opensOnClick(button: Int): Boolean = enabled && rightClick.value && button == InputConstants.MOUSE_BUTTON_RIGHT

    private fun mouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        val open = menu
        if (open != null) {
            dismiss()
            val row = open.layout.rowAt(mouseX, mouseY)
            if (row != null && button == InputConstants.MOUSE_BUTTON_LEFT) run(open.actions[row], open)
            return true
        }
        return opensOnClick(button) && open(mouseX, mouseY)
    }

    private fun dismiss() {
        val open = menu ?: return
        menu = null
        if (open.screen.focused === open) open.screen.setFocused(open.previousFocus)
    }

    private fun handleKey(key: KeyEvent): Boolean {
        val open = menu ?: return false
        when {
            key.isEscape -> dismiss()
            key.isConfirmation -> {
                dismiss()
                run(open.actions[open.selected], open)
            }
            key.key() == InputConstants.KEY_DOWN -> open.selected = (open.selected + 1).mod(open.actions.size)
            key.key() == InputConstants.KEY_UP -> open.selected = (open.selected - 1).mod(open.actions.size)
        }
        return true
    }

    private fun open(mouseX: Double, mouseY: Double): Boolean {
        val target = targetAt(mouseX, mouseY) ?: return false
        val actions = NameAction.entries.filter { it.label in shownActions.value }
        if (actions.isEmpty()) return false
        val client = Minecraft.getInstance()
        val font = client.font
        val contentWidth = (actions.map { font.width(it.label) } + font.width(target.name)).max()
        val window = client.window
        val layout = NameMenuLayout.place(
            mouseX.toInt(), mouseY.toInt(), contentWidth, actions.size, window.guiScaledWidth, window.guiScaledHeight,
        )
        val screen = client.gui.screen() as? ChatScreen ?: return false
        val popup = OpenMenu(screen, screen.focused, target, actions, layout, mouseX.toInt(), mouseY.toInt())
        menu = popup
        screen.setFocused(popup)
        return true
    }

    private fun targetAt(mouseX: Double, mouseY: Double): MenuTarget? {
        if (!enabled) return null
        val client = Minecraft.getInstance()
        val line = ChatTools.lineAt(mouseX, mouseY, client.window.guiScaledHeight) ?: return null
        val message = ChatTools.originalMessage(line.parent())
        val online = client.connection?.onlinePlayers?.map { it.profile.name() }.orEmpty()
        val name = ChatNameMenuLogic.target(hoveredText(line, mouseX), message.string, online) ?: return null
        return MenuTarget(name, message)
    }

    private fun hoveredText(line: GuiMessage.Line, mouseX: Double): ChatNameMenuLogic.Hovered {
        val client = Minecraft.getInstance()
        val font = client.font
        val localX = mouseX / client.options.chatScale().get() - ChatLineLocator.LEFT_PADDING
        val text = StringBuilder()
        var x = 0
        var index = -1
        var style: Style? = null
        line.content().accept { _, glyphStyle, codePoint ->
            val width = font.width(FormattedCharSequence.codepoint(codePoint, glyphStyle))
            if (index < 0 && localX >= x && localX < x + width) {
                index = text.length
                style = glyphStyle
            }
            text.appendCodePoint(codePoint)
            x += width
            true
        }
        val command = when (val click = style?.clickEvent) {
            is ClickEvent.RunCommand -> click.command()
            is ClickEvent.SuggestCommand -> click.command()
            else -> null
        }
        return ChatNameMenuLogic.Hovered(text.toString(), index, command)
    }

    private fun run(action: NameAction, menu: OpenMenu) {
        val target = menu.target
        when (action) {
            NameAction.MESSAGE -> menu.screen.insertText("/msg ${target.name} ", true)
            NameAction.COPY_NAME -> {
                Minecraft.getInstance().keyboardHandler.clipboard = target.name
                PopupManager.toast("copied name", target.name, tag = "chat_name_menu:copy")
            }
            NameAction.COPY_MESSAGE -> ChatTools.copy(target.message)
            else -> action.command(target.name)?.let(ClientFeedback::sendServerCommand)
        }
    }

    private fun render(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val open = menu ?: return
        val layout = open.layout
        val font = Minecraft.getInstance().font
        graphics.roundedFill(layout.x, layout.y, layout.right, layout.bottom, BACKGROUND)
        graphics.fill(layout.x, layout.y + NameMenuLayout.ROW_HEIGHT - 1, layout.right, layout.y + NameMenuLayout.ROW_HEIGHT, DIVIDER)
        graphics.text(font, open.target.name, layout.x + NameMenuLayout.PADDING, layout.y + TEXT_OFFSET, NAME_TEXT, false)
        val hovered = layout.rowAt(mouseX.toDouble(), mouseY.toDouble())
        if (mouseX != open.mouseX || mouseY != open.mouseY) {
            if (hovered != null) open.selected = hovered
            open.mouseX = mouseX
            open.mouseY = mouseY
        }
        open.actions.forEachIndexed { row, action ->
            val top = layout.rowTop(row)
            if (row == open.selected) graphics.roundedFill(layout.x, top, layout.right, top + NameMenuLayout.ROW_HEIGHT, HOVERED_BACKGROUND, RoundedBoxes.CONTROL_RADIUS)
            graphics.text(font, action.label, layout.x + NameMenuLayout.PADDING, top + TEXT_OFFSET, ACTION_TEXT, false)
        }
    }

    private data class MenuTarget(val name: String, val message: Component)

    private class OpenMenu(
        val screen: ChatScreen,
        val previousFocus: GuiEventListener?,
        val target: MenuTarget,
        val actions: List<NameAction>,
        val layout: NameMenuLayout,
        var mouseX: Int,
        var mouseY: Int,
    ) : GuiEventListener {
        private var focused = false
        var selected = 0

        override fun isFocused() = focused
        override fun setFocused(focused: Boolean) { this.focused = focused }
    }

    private const val TEXT_OFFSET = 2
    private const val BACKGROUND = 0xE0101010.toInt()
    private const val HOVERED_BACKGROUND = 0xA0404040.toInt()
    private const val DIVIDER = 0xFF404040.toInt()
    private const val NAME_TEXT = 0xFFFFFF55.toInt()
    private const val ACTION_TEXT = 0xFFDDDDDD.toInt()
}

internal enum class NameAction(val label: String) {
    PROFILE("profile viewer"),
    MESSAGE("message"),
    PARTY_INVITE("party invite"),
    ADD_FRIEND("add friend"),
    VISIT("visit"),
    COPY_NAME("copy name"),
    IGNORE("ignore"),
    COPY_MESSAGE("copy message");

    fun command(name: String): String? = when (this) {
        PROFILE -> "gsm pv $name"
        PARTY_INVITE -> "p invite $name"
        ADD_FRIEND -> "f add $name"
        VISIT -> "visit $name"
        IGNORE -> "ignore add $name"
        MESSAGE, COPY_NAME, COPY_MESSAGE -> null
    }
}

internal data class NameMenuLayout(val x: Int, val y: Int, val width: Int, val rows: Int) {
    val right: Int get() = x + width
    val bottom: Int get() = y + (rows + 1) * ROW_HEIGHT

    fun rowTop(row: Int): Int = y + (row + 1) * ROW_HEIGHT

    fun rowAt(mouseX: Double, mouseY: Double): Int? {
        if (mouseX < x || mouseX >= right) return null
        val row = floor((mouseY - y) / ROW_HEIGHT).toInt() - 1
        return row.takeIf { it in 0 until rows }
    }

    companion object {
        const val ROW_HEIGHT = 12
        const val PADDING = 4

        fun place(mouseX: Int, mouseY: Int, contentWidth: Int, rows: Int, screenWidth: Int, screenHeight: Int): NameMenuLayout {
            val width = contentWidth + PADDING * 2
            val height = (rows + 1) * ROW_HEIGHT
            val x = mouseX.coerceAtMost(screenWidth - width).coerceAtLeast(0)
            val y = (mouseY - height).coerceAtMost(screenHeight - height).coerceAtLeast(0)
            return NameMenuLayout(x, y, width, rows)
        }
    }
}

internal object ChatNameMenuLogic {
    data class Hovered(val text: String, val index: Int, val command: String?)

    private val commandTarget = Regex(
        """^/?(?:viewprofile|socialoptions|pv|visit|msg|w|tell|(?:p|party) (?:accept|invite|join)|(?:f|friend) (?:accept|add))\s+([A-Za-z0-9_]{1,16})(?:\s|$)""",
        RegexOption.IGNORE_CASE,
    )
    private val rankOrLevel = """(?:\[[^]]+] )?(?:[^\w\s\[]{1,2} )?(?:\[[^]]+] )?"""
    private val notices = listOf(
        Regex("""^$rankOrLevel(\w{1,16}) has invited you to join"""),
        Regex("""^$rankOrLevel(\w{1,16}) joined the party\."""),
        Regex("""^Party Finder > (\w{1,16}) joined the (?:dungeon )?group!"""),
        Regex("""^You have joined $rankOrLevel(\w{1,16})['’]s? party!"""),
        Regex("""^Friend request from $rankOrLevel(\w{1,16})"""),
        Regex("""^(?:Friend|Guild) > (\w{1,16}) (?:joined|left)\."""),
    )
    private val wordChar = Regex("[A-Za-z0-9_]")

    fun target(hovered: Hovered?, message: String, online: Collection<String>): String? {
        hovered?.command?.let(::nameFromCommand)?.let { return it }
        hovered?.let { wordAt(it.text, it.index) }?.let { word -> online.firstOrNull { it.equals(word, ignoreCase = true) } }?.let { return it }
        return messageName(message, online)
    }

    fun nameFromCommand(command: String): String? = commandTarget.find(command.trim())?.groupValues?.get(1)

    fun wordAt(text: String, index: Int): String? {
        if (index !in text.indices || !wordChar.matches(text[index].toString())) return null
        var start = index
        while (start > 0 && wordChar.matches(text[start - 1].toString())) start--
        var end = index + 1
        while (end < text.length && wordChar.matches(text[end].toString())) end++
        return text.substring(start, end).takeIf(ProfileNames::valid)
    }

    fun messageName(message: String, online: Collection<String>): String? {
        val clean = stripFormatting(message).trim()
        PlayerChatFormatLogic.sender(clean)?.let { sender ->
            if (sender.decorated || online.any { it.equals(sender.name, ignoreCase = true) }) return sender.name
        }
        return notices.firstNotNullOfOrNull { it.find(clean)?.groupValues?.get(1) }
    }
}
