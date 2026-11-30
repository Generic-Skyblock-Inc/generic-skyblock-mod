package dev.gsm.features.general

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ChatScreen
import java.util.Locale

internal object CommandAliases : Feature(
    "command_aliases", "Command Aliases", "short commands you type that run a longer one", Category.CHAT,
) {
    private const val SLOTS = 6

    private val slots = (1..SLOTS).map { number ->
        group("alias $number") {
            text("alias_${number}_name", "alias").describedAs("without the slash, like dh") to
                text("alias_${number}_command", "command").describedAs("like warp dungeon_hub, args you type get added")
        }
    }

    fun expand(command: String): String? {
        if (!enabled) return null
        val aliases = slots.mapNotNull { (name, target) -> CommandAliasesLogic.alias(name.value, target.value) }
        return CommandAliasesLogic.expand(command, aliases)
    }
}

internal object CommandAliasesLogic {
    data class Alias(val name: String, val command: String)

    fun alias(name: String, command: String): Alias? {
        val cleanName = name.trim().removePrefix("/").lowercase(Locale.ROOT)
        val cleanCommand = command.trim().removePrefix("/").trim()
        if (cleanName.isEmpty() || cleanName.any(Char::isWhitespace) || cleanCommand.isEmpty()) return null
        return Alias(cleanName, cleanCommand)
    }

    fun expand(command: String, aliases: List<Alias>): String? {
        val trimmed = command.trim()
        val name = trimmed.substringBefore(' ').lowercase(Locale.ROOT)
        val alias = aliases.firstOrNull { it.name == name } ?: return null
        val args = trimmed.substringAfter(' ', "").trim()
        return if (args.isEmpty()) alias.command else "${alias.command} $args"
    }
}

internal object TypedCommands {
    private var expanding = false

    @JvmStatic
    fun intercept(screen: ChatScreen, message: String, addToHistory: Boolean): Boolean {
        val typed = screen.normalizeChatMessage(message)
        if (!typed.startsWith("/")) return false
        val command = typed.substring(1)
        if (!expanding) {
            val expanded = CommandAliases.expand(command)
            if (expanded != null) {
                if (addToHistory) remember(typed)
                expanding = true
                try {
                    screen.handleChatInput("/$expanded", false)
                } finally {
                    expanding = false
                }
                return true
            }
        }
        if (!LeaveConfirm.blocks(command, nowMs())) return false
        if (addToHistory) remember(typed)
        return true
    }

    private fun remember(typed: String) {
        Minecraft.getInstance().gui.hud.chat.addRecentChat(typed)
    }
}
