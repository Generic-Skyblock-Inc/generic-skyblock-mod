package dev.gsm.features.general

import com.mojang.blaze3d.Blaze3D
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.features.dungeons.DungeonWaypoints
import dev.gsm.features.dungeons.routes.SecretRoutes
import dev.gsm.features.general.itemlist.ItemList
import dev.gsm.features.render.Waypoints
import dev.gsm.util.ClientFeedback
import dev.gsm.util.JsonFiles
import kotlinx.serialization.SerializationException
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.ChatScreen
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.network.chat.Component
import net.minecraft.util.Util
import org.slf4j.LoggerFactory
import java.awt.GraphicsEnvironment
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

internal object ConfigTransfer : Feature(
    "config_transfer", "config transfer", "copy, share and back up your config", Category.GENERAL,
    defaultEnabled = true, toggleable = false,
) {
    private val logger = LoggerFactory.getLogger(ConfigTransfer::class.java)
    private val paths get() = GsmPaths.default
    private val presets by lazy { ConfigPresetStore(paths.presetsDir) }
    private val shares by lazy { ConfigShareStore(GsmMod.config, paths) }
    private val includeSetups = toggle("include_setups", "include saved setups").storedLocally()
        .describedAs("adds aliases, buttons, favourites, waypoints and routes")

    init {
        action("copy", "copy share code") { report(::copyCode) }
        action("copy_json", "copy config json") { report(::copyJson) }
        action("paste", "paste from clipboard") { report(::paste) }
        action("export_file", "export to file") { report(::exportToFile) }
        action("import_file", "import from file") { report(::importFromFile) }
        action("undo_import", "undo last import") { report(::undo) }
        action("open_folder", "open config folder") { report(::openFolder) }
        action("presets", "manage presets") {
            val client = Minecraft.getInstance()
            if (client.player == null) ClientFeedback.sendClientMessage("join a world to manage presets")
            else client.schedule { client.gui.setScreen(ChatScreen("/gsm config preset ", false)) }
        }
    }

    fun command(): LiteralArgumentBuilder<FabricClientCommandSource> {
        fun operation(name: String, run: () -> String) = literal(name).executes { respond(it, run) }
        fun named(name: String, run: (String) -> String) = literal(name)
            .then(argument("name", StringArgumentType.string())
                .suggests { _, builder -> SharedSuggestionProvider.suggest(presets.names(), builder) }
                .executes { context -> respond(context) { run(StringArgumentType.getString(context, "name")) } })
        return literal("config")
            .then(operation("copy", ::copyCode).then(operation("json", ::copyJson)))
            .then(operation("paste", ::paste))
            .then(operation("export", ::exportToFile))
            .then(operation("import", ::importFromFile))
            .then(operation("undo", ::undo))
            .then(operation("folder", ::openFolder))
            .then(literal("preset")
                .then(operation("list", ::listPresets))
                .then(named("save", ::savePreset))
                .then(named("load", ::loadPreset))
                .then(named("delete", ::deletePreset)))
    }

    private fun copyCode(): String {
        Minecraft.getInstance().keyboardHandler.clipboard = ConfigShareCodec.encodeCode(shares.export(includeSetups.value))
        return "copied share code"
    }

    private fun copyJson(): String {
        Minecraft.getInstance().keyboardHandler.clipboard = exportJson()
        return "copied config json"
    }

    private fun paste(): String = loadText(Minecraft.getInstance().keyboardHandler.clipboard, "clipboard")

    private fun exportJson(): String = ConfigShareCodec.encodeJson(shares.export(includeSetups.value))

    private fun exportToFile(): String {
        JsonFiles.writeAtomic(paths.exportFile, "gsm-config-export-", exportJson())
        return "exported config to ${paths.exportFile.fileName}"
    }

    private fun importFromFile(): String {
        val file = paths.exportFile
        val text = ConfigShareCodec.readFile(file)
            ?: throw IllegalArgumentException("no ${file.fileName} in config/gsm")
        return loadText(text, file.fileName.toString())
    }

    private fun openFolder(): String {
        val folder = Files.createDirectories(paths.root).toAbsolutePath()
        if (!GraphicsEnvironment.isHeadless()) {
            try {
                val legacy = try {
                    Util.OS::class.java.getMethod("openPath", Path::class.java)
                } catch (_: NoSuchMethodException) {
                    null
                }
                if (legacy != null) legacy.invoke(Util.getPlatform(), folder)
                else Blaze3D::class.java.getMethod("openPath", Path::class.java).invoke(null, folder)
            } catch (error: ReflectiveOperationException) {
                logger.warn("Could not open GSM config folder", error)
            }
        }
        return "config folder $folder"
    }

    private fun listPresets(): String = presets.names().ifEmpty { null }?.joinToString(", ", prefix = "presets ") ?: "no presets yet"

    private fun savePreset(name: String): String {
        val normalized = ConfigPresetStore.normalize(name)
        presets.save(normalized, exportJson())
        return "saved preset $normalized"
    }

    private fun loadPreset(name: String): String = loadText(presets.read(name), "preset ${ConfigPresetStore.normalize(name)}")

    private fun deletePreset(name: String): String =
        if (presets.delete(name)) "deleted preset ${ConfigPresetStore.normalize(name)}" else "no preset ${ConfigPresetStore.normalize(name)}"

    private fun loadText(text: String, source: String): String {
        reloadSetups(shares.import(text, ::checkSetups))
        return "loaded $source, undo with /gsm config undo"
    }

    private fun undo(): String {
        reloadSetups(shares.undo(::checkSetups))
        return "restored config before import"
    }

    private fun checkSetups(sections: Set<PortableSetup>) {
        if (PortableSetup.SECRET_ROUTES in sections) SecretRoutes.requireNoRecording()
    }

    private fun reloadSetups(sections: Set<PortableSetup>) {
        for (section in sections) {
            when (section) {
                PortableSetup.SHORTCUTS -> Unit
                PortableSetup.INVENTORY_BUTTONS -> InventoryButtons.reloadButtons()
                PortableSetup.ITEM_FAVOURITES -> ItemList.reloadFavourites()
                PortableSetup.WAYPOINT_GROUPS -> Waypoints.reloadGroups()
                PortableSetup.DUNGEON_WAYPOINTS -> DungeonWaypoints.reloadWaypoints()
                PortableSetup.SECRET_ROUTES -> SecretRoutes.reloadRoutes()
            }
        }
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
    } catch (error: Exception) {
        if (error !is IOException && error !is SecurityException) throw error
        logger.warn("Config transfer failed", error)
        "couldnt read or write the config file" to false
    }
}
