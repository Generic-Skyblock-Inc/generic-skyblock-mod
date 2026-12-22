package dev.gsm.features.general

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.command.ShortcutRegistry
import dev.gsm.core.config.ConfigManager
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.normalizeKeybind
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.DungeonState
import dev.gsm.ui.GsmUiBridge
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import net.minecraft.SharedConstants
import net.minecraft.client.Minecraft
import net.minecraft.client.input.KeyEvent
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

@Serializable
internal data class Hotkey(
    val key: String = "", val command: String, val islands: Set<String> = emptySet(), val enabled: Boolean = true,
)

@Serializable
internal data class HotkeyFile(val hotkeys: List<Hotkey> = emptyList())

internal enum class HotkeyProblem { NO_COMMAND, TOO_LONG }

internal object HotkeyCodec {
    fun decode(content: String): List<Hotkey> {
        val hotkeys = JsonFiles.prettyJson.decodeFromString<HotkeyFile>(content).hotkeys
        require(hotkeys.all { clean(it.key, it.command, it.islands, it.enabled) == it }) { "invalid hotkeys" }
        return hotkeys
    }

    fun encode(hotkeys: List<Hotkey>): String? =
        hotkeys.takeIf { it.isNotEmpty() }?.let { JsonFiles.prettyJson.encodeToString(HotkeyFile(it)) }

    fun problem(command: String): HotkeyProblem? {
        val clean = ShortcutRegistry.sanitizeCommand(command) ?: return HotkeyProblem.NO_COMMAND
        return if (clean.length > SharedConstants.MAX_USER_INPUT_COMMAND_LENGTH) HotkeyProblem.TOO_LONG else null
    }

    fun clean(key: String, command: String, islands: Set<String>, enabled: Boolean = true): Hotkey? {
        if (problem(command) != null) return null
        return Hotkey(
            normalizeKeybind(key),
            checkNotNull(ShortcutRegistry.sanitizeCommand(command)),
            ShortcutIslands.options.filterTo(LinkedHashSet()) { it in islands },
            enabled,
        )
    }
}

internal class HotkeyStore(private val path: Path) {
    fun load(): List<Hotkey> = JsonFiles.readRecoverable(path) { content, _ -> HotkeyCodec.decode(content) }.orEmpty()

    fun save(hotkeys: List<Hotkey>) = JsonFiles.writeOrDelete(path, "gsm-hotkeys-", HotkeyCodec.encode(hotkeys))
}

internal object CommandHotkeysLogic {
    fun match(hotkeys: List<Hotkey>, keyName: String, island: SkyBlockIsland, inBoss: Boolean = false): Hotkey? {
        if (keyName.isEmpty() || keyName == InputConstants.UNKNOWN.name) return null
        val matching = hotkeys.filter { it.enabled && it.key == keyName && ShortcutIslands.allows(it.islands, island, inBoss) }
        return matching.firstOrNull { inBoss && ShortcutIslands.DUNGEON_BOSS in it.islands }
            ?: matching.firstOrNull { it.islands.isNotEmpty() }
            ?: matching.firstOrNull()
    }
}

@GsmFeature
internal object CommandHotkeys : Feature(
    "command_hotkeys", "Command Hotkeys", "keys that run a command", Category.GENERAL, defaultEnabled = true,
) {
    private val logger = LoggerFactory.getLogger(CommandHotkeys::class.java)
    val store by lazy { HotkeyStore(GsmPaths.default.let { paths -> paths.resolveFile(paths.hotkeysFile) }) }
    private var loaded: List<Hotkey>? = null

    val hotkeys: List<Hotkey>
        get() = loaded ?: read().also { loaded = it }

    init {
        action("edit", "Edit Hotkeys") { Minecraft.getInstance().schedule(GsmUiBridge::openHotkeys) }
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (event.consumed || Minecraft.getInstance().gui.screen() != null) return@listen
            val hotkey = matching(event.key) ?: return@listen
            event.consume()
            val command = CommandAliases.expand(hotkey.command) ?: hotkey.command
            if (!ShortcutRegistry.sendServerCommand(command)) ClientFeedback.sendClientError("couldnt run hotkey")
        }
    }

    private fun matching(key: KeyEvent): Hotkey? =
        CommandHotkeysLogic.match(
            hotkeys, InputUtil.input(key).name, GsmMod.skyBlock.island, DungeonState.progress?.bossEntered == true,
        )

    fun load(): List<Hotkey> = store.load().also { loaded = it }

    fun save(next: List<Hotkey>) {
        store.save(next)
        loaded = next
    }

    fun reloadHotkeys() {
        loaded = null
    }

    private fun read(): List<Hotkey> = try {
        store.load()
    } catch (error: IOException) {
        logger.warn("Could not read hotkeys", error)
        emptyList()
    } catch (error: IllegalArgumentException) {
        logger.warn("Hotkeys were corrupt, starting fresh", error)
        emptyList()
    }
}

internal object HotkeySlotMigration {
    private val logger = LoggerFactory.getLogger(HotkeySlotMigration::class.java)
    private val slotKey = Regex("custom_(key|cmd|islands)_(\\d+)")
    private val quickKeys = linkedMapOf(
        "key_wardrobe" to "wardrobe", "key_pets" to "pets", "key_storage" to "storage",
        "key_enderchest" to "enderchest", "key_bazaar" to "bz", "key_auction_house" to "ah",
        "key_equipment" to "eq", "key_loadouts" to "loadout",
    )

    fun run(config: ConfigManager, store: () -> HotkeyStore): Boolean = config.migrateRetiredSettings(listOf(migration(store)))

    fun migration(store: () -> HotkeyStore) = ConfigManager.RetiredMigration(Shortcuts) { retired -> migrate(retired, store) }

    private fun migrate(retired: Map<String, JsonElement>, resolveStore: () -> HotkeyStore): Set<String> {
        val migrated = mutableSetOf<String>()
        val added = mutableListOf<Hotkey>()
        for ((id, command) in quickKeys) {
            val key = retired[id] ?: continue
            migrated += id
            HotkeyCodec.clean(text(key), command, emptySet())?.takeIf { it.key.isNotEmpty() }?.let(added::add)
        }
        val slots = retired.keys.mapNotNull { slotKey.matchEntire(it)?.groupValues?.get(2)?.toIntOrNull() }.distinct().sorted()
        for (slot in slots) {
            val keys = setOf("custom_key_$slot", "custom_cmd_$slot", "custom_islands_$slot").filterTo(mutableSetOf()) { it in retired }
            val command = text(retired["custom_cmd_$slot"])
            if (command.isBlank()) {
                migrated += keys
                continue
            }
            val hotkey = HotkeyCodec.clean(text(retired["custom_key_$slot"]), command, islands(retired["custom_islands_$slot"]))
            if (hotkey == null) {
                logger.warn("Skipped invalid custom keybind slot {} in config.json, {}", slot, command)
                continue
            }
            added += hotkey
            migrated += keys
        }
        if (added.isNotEmpty()) {
            val store = resolveStore()
            val current = store.load()
            store.save(current + added.filterNot { it in current })
            if (current.isEmpty() && !Shortcuts.enabled) CommandHotkeys.enabled = false
        }
        return migrated
    }

    private fun text(element: JsonElement?): String = (element as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

    private fun islands(element: JsonElement?): Set<String> = (element as? JsonArray).orEmpty().mapNotNullTo(HashSet()) {
        (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
    }
}
