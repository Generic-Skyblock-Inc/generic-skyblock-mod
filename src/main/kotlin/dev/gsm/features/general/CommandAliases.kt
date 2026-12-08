package dev.gsm.features.general

import dev.gsm.command.ShortcutRegistry
import dev.gsm.core.config.ConfigManager
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.GsmUiBridge
import dev.gsm.util.nowMs
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import net.minecraft.SharedConstants
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ChatScreen
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object CommandAliases : Feature(
    "command_aliases", "Command Aliases", "short commands you type that run a longer one", Category.GENERAL,
) {
    private val logger = LoggerFactory.getLogger(CommandAliases::class.java)
    val aliases by lazy { ShortcutRegistry(GsmPaths.default.let { paths -> paths.resolveFile(paths.shortcutsFile) }) }

    init {
        action("edit", "Edit Aliases") { Minecraft.getInstance().schedule(GsmUiBridge::openAliases) }
    }

    fun expand(command: String): String? {
        if (!enabled) return null
        return try {
            CommandAliasesLogic.expand(command, aliases)
        } catch (error: IOException) {
            logger.warn("Could not read command aliases", error)
            null
        } catch (error: IllegalArgumentException) {
            logger.warn("Could not read command aliases", error)
            null
        }
    }
}

internal object CommandAliasesLogic {
    fun expand(command: String, aliases: ShortcutRegistry): String? {
        val trimmed = command.trim()
        val name = trimmed.substringBefore(' ')
        if (!ShortcutRegistry.isValidName(name)) return null
        val target = aliases.resolveAlias(name) ?: return null
        val args = trimmed.substringAfter(' ', "").trim()
        return if (args.isEmpty()) target else "$target $args"
    }
}

internal object AliasSlotMigration {
    private val logger = LoggerFactory.getLogger(AliasSlotMigration::class.java)
    private val slotKey = Regex("alias_(\\d+)_(name|command)")

    fun run(config: ConfigManager, aliases: () -> ShortcutRegistry): Boolean = config.migrateRetiredSettings(listOf(migration(aliases)))

    fun migration(aliases: () -> ShortcutRegistry) = ConfigManager.RetiredMigration(CommandAliases) { retired -> migrate(retired, aliases) }

    private fun migrate(retired: Map<String, JsonElement>, resolveAliases: () -> ShortcutRegistry): Set<String> {
        val aliases by lazy(resolveAliases)
        val slots = retired.keys.mapNotNull { slotKey.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }.distinct().sortedDescending()
        val migrated = mutableSetOf<String>()
        for (slot in slots) {
            val keys = setOf("alias_${slot}_name", "alias_${slot}_command").filterTo(mutableSetOf()) { it in retired }
            val name = text(retired["alias_${slot}_name"]).trim().removePrefix("/")
            val command = text(retired["alias_${slot}_command"])
            if (name.isBlank() && command.isBlank()) {
                migrated += keys
                continue
            }
            val clean = ShortcutRegistry.sanitizeCommand(command)
            if (clean == null || clean.length > SharedConstants.MAX_USER_INPUT_COMMAND_LENGTH || ShortcutRegistry.problem(name, command) != null) {
                logger.warn("Skipped invalid command alias slot {} in config.json, {} -> {}", slot, name, command)
                continue
            }
            val replaced = aliases.resolveAlias(name)
            aliases.addAlias(name, command)
            if (replaced != null && replaced != clean) {
                logger.warn("Command alias slot {} replaced alias {} -> {}", slot, name, replaced)
            }
            migrated += keys
        }
        return migrated
    }

    private fun text(element: JsonElement?): String = (element as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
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
