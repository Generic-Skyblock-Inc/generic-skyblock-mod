package dev.gsm.features.settings

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.chat.ChatTabs
import dev.gsm.features.dungeons.DungeonWaypoints
import dev.gsm.features.dungeons.routes.SecretRoutes
import dev.gsm.features.general.CommandHotkeys
import dev.gsm.features.general.configimport.ConfigImportLogic
import dev.gsm.features.general.configimport.ConvertOptions
import dev.gsm.features.general.configimport.ImportApplySummary
import dev.gsm.features.general.configimport.ImportSelection
import dev.gsm.features.general.configimport.ModSwitchPlan
import dev.gsm.features.general.configimport.SourceId
import dev.gsm.features.general.configimport.SourceInput
import dev.gsm.features.inventory.InventoryButtons
import dev.gsm.features.inventory.itemlist.ItemList
import dev.gsm.features.render.Waypoints
import dev.gsm.ui.GsmUiBridge
import dev.gsm.ui.GsmUiInit
import dev.gsm.util.ClientFeedback
import dev.gsm.util.FolderOpener
import kotlinx.serialization.SerializationException
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.commands.SharedSuggestionProvider
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files

@GsmFeature
internal object ConfigTransfer : Feature(
    "config_transfer", "Config Transfer", "share your config", Category.SETTINGS,
    defaultEnabled = true, toggleable = false,
) {
    private val logger = LoggerFactory.getLogger(ConfigTransfer::class.java)
    private val paths get() = GsmPaths.default
    private val shares by lazy { ConfigShareStore(GsmMod.config, paths) }
    internal val profiles by lazy { ConfigProfiles(GsmMod.config, shares, paths.dataDir.resolve("config-profiles.json")) }
    private val includeSetups = toggle("include_setups", "Include Saved Setups").storedLocally()
        .describedAs("adds aliases, buttons, favourites, waypoints and routes")

    init {
        action("import_mods", "Import from Other Mods") { Minecraft.getInstance().schedule(GsmUiBridge::openConfigImport) }
        action("copy", "Copy Share Code") { report(::copyCode) }
        action("paste", "Paste from Clipboard") { report(::paste) }
        action("undo_import", "Undo Last Import") { report(::undo) }.describedAs("also undoes pasted feature settings and profile switches")
        action("profiles", "Config Profiles") { Minecraft.getInstance().schedule(::openProfiles) }
            .describedAs("aliases, waypoints and other saved setups stay shared")
        action("open_folder", "Open Config Folder") { report(::openFolder) }
    }

    @GsmCommand
    fun command(): LiteralArgumentBuilder<FabricClientCommandSource> {
        fun operation(name: String, description: String, run: () -> String) =
            literal(name, description).executes { respond(it, run) }
        return literal("config", "opens config transfer")
            .executes { context ->
                context.source.client.schedule { GsmUiBridge.openFeature(this) }
                1
            }
            .then(literal("import", "imports config from other skyblock mods").executes { context ->
                context.source.client.schedule(GsmUiBridge::openConfigImport)
                1
            })
            .then(operation("copy", "copies a share code of your config", ::copyCode))
            .then(operation("paste", "loads a share code or config.json from your clipboard", ::paste))
            .then(operation("undo", "undoes the last import, settings paste or profile switch", ::undo))
            .then(profileCommand())
            .then(operation("folder", "opens the config folder", ::openFolder))
    }

    private fun profileCommand() = literal("profile", "switches config profiles, opens the list without a name")
        .executes { context ->
            context.source.client.schedule(::openProfiles)
            1
        }
        .then(argument("name", StringArgumentType.greedyString())
            .suggests { _, builder -> SharedSuggestionProvider.suggest(profileNames(), builder) }
            .executes { context ->
                respond(context) { switched(profiles.switch(profiles.named(StringArgumentType.getString(context, "name")).id)) }
            })

    private fun profileNames(): List<String> = try {
        profiles.list().filterNot { it.id == profiles.activeId }.map(ConfigProfile::name)
    } catch (error: IOException) {
        logger.debug("Could not suggest config profiles", error)
        emptyList()
    }

    private fun openProfiles() = GsmUiInit.openWhenSkijaReady { it.gui.setScreen(ConfigProfilesScreen(it.gui.screen())) }

    internal fun switched(profile: ConfigProfile): String = "switched to ${profile.name}, undo with /gsm config undo"

    internal fun copyFeature(feature: Feature): Pair<String, Boolean> = attempt {
        Minecraft.getInstance().keyboardHandler.clipboard = FeatureSettingsCodec.encode(feature)
        "copied ${feature.name} settings"
    }

    internal fun pasteFeature(feature: Feature): Pair<String, Boolean> = attempt {
        val changes = shares.importFeature(feature, Minecraft.getInstance().keyboardHandler.clipboard)
        if (changes.settings == 0) changes.describe() else "${changes.describe()}, undo with /gsm config undo"
    }

    internal fun applyModImport(
        inputs: List<SourceInput>,
        selection: ImportSelection,
        options: ConvertOptions,
        undoSession: Any? = null,
        switchPlans: Map<SourceId, ModSwitchPlan> = emptyMap(),
    ): ImportApplySummary {
        val summary = ConfigImportLogic.apply(inputs, selection, GsmMod.features, shares, options, ::checkSetups, undoSession, switchPlans)
        reloadSetups(summary.touchedSetups)
        return summary
    }

    private fun copyCode(): String {
        Minecraft.getInstance().keyboardHandler.clipboard = ConfigShareCodec.encodeCode(shares.export(includeSetups.value))
        return "copied share code"
    }

    private fun paste(): String {
        val before = shares.export(includeSetups = false).config
        reloadSetups(shares.import(Minecraft.getInstance().keyboardHandler.clipboard, ::checkSetups))
        val changes = ConfigChanges.between(before, shares.export(includeSetups = false).config)
        return "loaded clipboard, ${changes.describe()}, undo with /gsm config undo"
    }

    private fun openFolder(): String {
        val folder = Files.createDirectories(paths.root).toAbsolutePath()
        FolderOpener.open(folder)
        return "config folder $folder"
    }

    private fun undo(): String {
        reloadSetups(profiles.undo(::checkSetups))
        return "restored your previous config"
    }

    private fun checkSetups(sections: Set<PortableSetup>) {
        if (PortableSetup.SECRET_ROUTES in sections) SecretRoutes.requireNoRecording()
    }

    private fun reloadSetups(sections: Set<PortableSetup>) {
        for (section in sections) {
            when (section) {
                PortableSetup.SHORTCUTS -> Unit
                PortableSetup.HOTKEYS -> CommandHotkeys.reloadHotkeys()
                PortableSetup.CHAT_TABS -> ChatTabs.reloadTabs()
                PortableSetup.INVENTORY_BUTTONS -> InventoryButtons.reloadButtons()
                PortableSetup.ITEM_FAVOURITES -> ItemList.reloadFavourites()
                PortableSetup.WAYPOINT_GROUPS -> Waypoints.library.reload()
                PortableSetup.DUNGEON_WAYPOINTS -> DungeonWaypoints.reloadWaypoints()
                PortableSetup.SECRET_ROUTES -> SecretRoutes.reloadRoutes()
            }
        }
    }

    private fun respond(context: CommandContext<FabricClientCommandSource>, action: () -> String): Int {
        val (message, ok) = attempt(action)
        if (ok) context.source.sendFeedback(ClientFeedback.chatMessage(message)) else context.source.sendError(ClientFeedback.chatError(message))
        return if (ok) 1 else 0
    }

    private fun report(action: () -> String) {
        val (message, ok) = attempt(action)
        if (ok) ClientFeedback.sendClientMessage(message) else ClientFeedback.sendClientError(message)
    }

    internal fun attempt(action: () -> String): Pair<String, Boolean> = try {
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
