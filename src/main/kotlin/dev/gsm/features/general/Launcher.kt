package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.command.ShortcutRegistry
import dev.gsm.core.config.ActionSetting
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.Setting
import dev.gsm.core.config.SettingEntry
import dev.gsm.core.config.SettingKind
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.GsmUiBridge
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import net.minecraft.client.Minecraft
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object Launcher : Feature(
    "launcher", "Launcher", "search bar for features, warps and commands", Category.GENERAL, defaultEnabled = true,
) {
    val openKey = keybind("open_key", "Open Key", "key.keyboard.right.control")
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
            for (feature in GsmMod.features.features) {
                if (feature === Launcher) continue
                val here = island != null && island in feature.islands
                add(featureEntry(feature, here))
                feature.settings.filter { it.kind != SettingKind.HUD && it.visibleWhen() }.mapTo(this) { settingEntry(feature, it, here) }
            }
            addAll(pages())
            if (Minecraft.getInstance().player != null) {
                addAll(aliases())
                addAll(shortcuts())
            }
        }
    }

    fun hereLabel(): String? = GsmMod.skyBlock.takeIf { it.inSkyBlock }?.island?.displayName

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
            "feature:${feature.id}", LaunchKind.FEATURE, feature.name, feature.category.uiName,
            primary = toggle ?: settings,
            secondary = settings.takeIf { toggle != null && feature.settings.isNotEmpty() },
            keywords = listOfNotNull(feature.description.lowercase(), feature.category.searchAlias) + feature.settings.map { it.name.lowercase() },
            category = feature.category,
            here = here,
            state = if (feature.toggleable) feature::enabled else null,
        )
    }

    private fun settingEntry(feature: Feature, setting: SettingEntry, here: Boolean): LaunchEntry {
        val open = LaunchAction("settings", keepOpen = false) { GsmUiBridge.openFeature(feature, setting.name) }
        val toggle = booleanSetting(setting)
        val primary = when {
            toggle != null -> LaunchAction("toggle", keepOpen = true) {
                if (!FeatureSettingToggle.flip(feature, toggle)) GsmUiBridge.openFeature(feature, setting.name)
            }
            setting is ActionSetting -> LaunchAction("run", keepOpen = false, setting::run)
            else -> open
        }
        return LaunchEntry(
            "setting:${feature.id}.${setting.id}", LaunchKind.SETTING, setting.name,
            listOfNotNull(feature.name, setting.group).joinToString(", "),
            primary = primary,
            secondary = open.takeIf { primary !== open },
            keywords = listOf(setting.description.lowercase(), feature.description.lowercase()),
            category = feature.category,
            here = here,
            state = toggle?.let { { FeatureSettingToggle.isOn(feature, it) } },
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun booleanSetting(setting: SettingEntry): Setting<Boolean>? =
        if (setting.kind == SettingKind.TOGGLE && setting is Setting<*>) setting as Setting<Boolean> else null

    private fun pages() = listOf(
        page("menu", "GSM Menu", GsmUiBridge::openMain),
        page("hud", "HUD Editor", GsmUiBridge::openHud),
        page("aliases", "Edit Aliases", GsmUiBridge::openAliases),
        page("waypoints", "Edit Waypoints", GsmUiBridge::openWaypoints),
        page("chat_tabs", "Edit Chat Tabs") { GsmUiBridge.openChatTabs() },
    )

    private fun page(id: String, title: String, open: () -> Unit) =
        LaunchEntry("page:$id", LaunchKind.PAGE, title, "Menu", LaunchAction("open", keepOpen = false, open))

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

internal object FeatureSettingToggle {
    fun isOn(feature: Feature, toggle: Setting<Boolean>): Boolean = toggle.value && featureOn(feature)

    fun flip(feature: Feature, toggle: Setting<Boolean>): Boolean {
        if (!featureOn(feature)) return false
        toggle.value = !toggle.value
        return true
    }

    private fun featureOn(feature: Feature): Boolean = feature.enabled || !feature.toggleable
}
