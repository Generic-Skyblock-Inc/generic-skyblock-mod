package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.command.ShortcutRegistry
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.ui.GsmUiBridge
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import net.minecraft.client.Minecraft
import org.slf4j.LoggerFactory
import java.io.IOException

internal object Launcher : Feature(
    "launcher", "Launcher", "search bar for features, warps and commands", Category.GENERAL, defaultEnabled = true,
) {
    val openKey = keybind("open_key", "open key", "key.keyboard.right.control")
    private val logger = LoggerFactory.getLogger(Launcher::class.java)
    private val store by lazy { LaunchUses(with(GsmPaths.default) { resolveFile(launcherFile) }) }
    private var loadedUses: Map<String, Int>? = null
    private var usesWritable = true

    val uses: Map<String, Int>
        get() = loadedUses ?: readUses().also { loadedUses = it }

    init {
        GsmMod.events.subscribe<KeyPressEvent>(enabledCheck = { enabled }) { event ->
            if (event.consumed || Minecraft.getInstance().gui.screen() != null) return@subscribe
            if (!InputUtil.matchesKey(openKey.value, event.key)) return@subscribe
            event.consume()
            GsmUiBridge.openLauncher()
        }
    }

    fun entries(): List<LaunchEntry> {
        val state = GsmMod.skyBlock
        val island = state.island.takeIf { state.inSkyBlock }
        return buildList {
            GsmMod.features.features.filter { it !== Launcher }.mapTo(this) { feature ->
                featureEntry(feature, island != null && island in feature.islands)
            }
            addAll(pages())
            if (Minecraft.getInstance().player != null) {
                addAll(aliases())
                addAll(shortcuts())
            }
        }
    }

    fun hereLabel(): String? = GsmMod.skyBlock.takeIf { it.inSkyBlock }?.island?.displayName?.lowercase()

    fun commandEntry(command: String): LaunchEntry? {
        val clean = ShortcutRegistry.sanitizeCommand(command) ?: return null
        if (Minecraft.getInstance().player == null) return null
        return LaunchEntry("command", LaunchKind.COMMAND, "/$clean", "run command", runCommand(clean))
    }

    fun used(entry: LaunchEntry) {
        if (entry.kind == LaunchKind.COMMAND) return
        val next = LaunchUses.record(uses, entry.id)
        loadedUses = next
        if (!usesWritable) return
        try {
            store.save(next)
        } catch (error: IOException) {
            logger.warn("Could not save launcher usage", error)
        }
    }

    private fun featureEntry(feature: Feature, here: Boolean): LaunchEntry {
        val settings = LaunchAction("settings", keepOpen = false) { GsmUiBridge.openFeature(feature) }
        val toggle = if (feature.toggleable) LaunchAction("toggle", keepOpen = true) { feature.enabled = !feature.enabled } else null
        return LaunchEntry(
            "feature:${feature.id}", LaunchKind.FEATURE, feature.name.lowercase(), feature.category.uiName.lowercase(),
            primary = toggle ?: settings,
            secondary = settings.takeIf { toggle != null && feature.settings.isNotEmpty() },
            keywords = listOf(feature.description.lowercase()) + feature.settings.map { it.name.lowercase() },
            category = feature.category,
            here = here,
            state = if (feature.toggleable) feature::enabled else null,
        )
    }

    private fun pages() = listOf(
        page("menu", "gsm menu", GsmUiBridge::openMain),
        page("hud", "hud editor", GsmUiBridge::openHud),
        page("aliases", "edit aliases", GsmUiBridge::openAliases),
    )

    private fun page(id: String, title: String, open: () -> Unit) =
        LaunchEntry("page:$id", LaunchKind.PAGE, title, "menu", LaunchAction("open", keepOpen = false, open))

    private fun aliases(): List<LaunchEntry> {
        val aliases = try {
            CommandAliases.aliases.listAliases()
        } catch (error: IOException) {
            logger.warn("Could not read command aliases", error)
            return emptyList()
        } catch (error: IllegalArgumentException) {
            logger.warn("Could not read command aliases", error)
            return emptyList()
        }
        return aliases.map { (name, command) ->
            LaunchEntry("alias:$name", LaunchKind.ALIAS, "/$name", command, runCommand(command), keywords = listOf(command.lowercase()))
        }
    }

    private fun shortcuts(): List<LaunchEntry> =
        ShortcutRegistry.builtIns.entries.groupBy({ it.value }, { it.key }).map { (shortcut, names) ->
            val title = if (shortcut.group == ShortcutRegistry.Group.INSTANCE) "join ${names.first()}" else shortcut.command.lowercase()
            LaunchEntry(
                "shortcut:${shortcut.command}", LaunchKind.SHORTCUT, title, names.joinToString(" ") { "/$it" },
                runCommand(shortcut.command),
                keywords = listOf(shortcut.command.lowercase(), shortcut.group.name.lowercase()),
            )
        }

    private fun runCommand(command: String) = LaunchAction("run", keepOpen = false) { ClientFeedback.sendServerCommand(command) }

    private fun readUses(): Map<String, Int> = try {
        store.load()
    } catch (error: IOException) {
        logger.warn("Could not read launcher usage, not saving it this session", error)
        usesWritable = false
        emptyMap()
    } catch (error: IllegalArgumentException) {
        logger.warn("Launcher usage was corrupt, starting fresh", error)
        emptyMap()
    }
}
