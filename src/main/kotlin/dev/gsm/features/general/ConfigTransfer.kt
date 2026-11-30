package dev.gsm.features.general

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import dev.gsm.GsmMod
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.util.ClientFeedback
import kotlinx.serialization.SerializationException
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.network.chat.Component
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException

internal object ConfigTransfer : Feature(
    "config_transfer", "Config Transfer", "copy, share and back up your config", Category.GENERAL,
    defaultEnabled = true, toggleable = false,
) {
    private const val BACKUP = "before_import"
    private val logger = LoggerFactory.getLogger(ConfigTransfer::class.java)
    private val gsmDirectory get() = FabricLoader.getInstance().configDir.resolve("gsm")
    private val presets by lazy { ConfigPresetStore(gsmDirectory.resolve("presets")) }
    private val exportFile get() = gsmDirectory.resolve("config-export.json")

    init {
        action("copy", "Copy to clipboard") { report { copy() } }
        action("paste", "Paste from clipboard") { report { paste() } }
        action("export_file", "Export to file") { report { exportToFile() } }
        action("import_file", "Import from file") { report { importFromFile() } }
        action("undo_import", "Undo last import") { report { loadPreset(BACKUP) } }
    }

    fun command(): LiteralArgumentBuilder<FabricClientCommandSource> {
        fun named(action: String, run: (String) -> String) = literal(action)
            .then(argument("name", StringArgumentType.word())
                .suggests { _, builder -> SharedSuggestionProvider.suggest(presets.names(), builder) }
                .executes { context -> respond(context) { run(StringArgumentType.getString(context, "name")) } })
        return literal("config")
            .then(literal("copy").executes { respond(it, ::copy) })
            .then(literal("paste").executes { respond(it, ::paste) })
            .then(literal("export").executes { respond(it, ::exportToFile) })
            .then(literal("import").executes { respond(it, ::importFromFile) })
            .then(literal("undo").executes { respond(it) { loadPreset(BACKUP) } })
            .then(literal("preset")
                .then(literal("list").executes { respond(it, ::listPresets) })
                .then(named("save", ::savePreset))
                .then(named("load", ::loadPreset))
                .then(named("delete", ::deletePreset)))
    }

    private fun copy(): String {
        Minecraft.getInstance().keyboardHandler.clipboard = GsmMod.config.exportText()
        return "copied config to clipboard"
    }

    private fun paste(): String = loadText(Minecraft.getInstance().keyboardHandler.clipboard, "clipboard")

    private fun exportToFile(): String {
        Files.createDirectories(exportFile.parent)
        Files.writeString(exportFile, GsmMod.config.exportText())
        return "exported config to ${exportFile.fileName}"
    }

    private fun importFromFile(): String {
        val text = try {
            Files.readString(exportFile)
        } catch (_: NoSuchFileException) {
            throw IllegalArgumentException("no ${exportFile.fileName} in config/gsm")
        }
        return loadText(text, exportFile.fileName.toString())
    }

    private fun listPresets(): String = presets.names().ifEmpty { null }?.joinToString(", ", prefix = "presets: ") ?: "no presets yet"

    private fun savePreset(name: String): String {
        presets.save(name, GsmMod.config.exportText())
        return "saved preset ${ConfigPresetStore.normalize(name)}"
    }

    private fun loadPreset(name: String): String = loadText(presets.read(name), "preset ${ConfigPresetStore.normalize(name)}")

    private fun deletePreset(name: String): String =
        if (presets.delete(name)) "deleted preset ${ConfigPresetStore.normalize(name)}" else "no preset ${ConfigPresetStore.normalize(name)}"

    private fun loadText(text: String, source: String): String {
        require(text.isNotBlank()) { "$source is empty" }
        require(text.length <= ConfigPresetStore.MAX_TEXT_CHARS) { "$source is too big" }
        presets.save(BACKUP, GsmMod.config.exportText())
        GsmMod.config.importText(text)
        if (!GsmMod.config.save()) return "loaded $source but couldnt save it · ${GsmMod.config.lastSaveError.orEmpty()}"
        return "loaded $source · undo with /gsm config undo"
    }

    private fun respond(context: CommandContext<FabricClientCommandSource>, action: () -> String): Int {
        val (message, ok) = attempt(action)
        if (ok) context.source.sendFeedback(Component.literal(message)) else context.source.sendError(Component.literal(message))
        return if (ok) 1 else 0
    }

    private fun report(action: () -> String) {
        ClientFeedback.sendClientMessage(attempt(action).first)
    }

    private fun attempt(action: () -> String): Pair<String, Boolean> = try {
        action() to true
    } catch (_: SerializationException) {
        "not valid config json" to false
    } catch (error: IllegalArgumentException) {
        (error.message ?: "not a gsm config") to false
    } catch (error: IOException) {
        logger.warn("Config transfer failed", error)
        "couldnt read or write the config file" to false
    }
}
