package dev.gsm.features.settings

import dev.gsm.command.ShortcutRegistry
import dev.gsm.core.config.ConfigManager
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.feature.Feature
import dev.gsm.features.chat.ChatTabsCodec
import dev.gsm.features.dungeons.DungeonWaypointCodec
import dev.gsm.features.dungeons.routes.SecretRouteCodec
import dev.gsm.features.general.HotkeyCodec
import dev.gsm.features.inventory.InventoryButtonFile
import dev.gsm.features.render.WaypointGroupFile
import dev.gsm.util.JsonFiles
import dev.gsm.util.JsonFiles.prettyJson
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

internal const val MAX_JSON_BYTES = 4 * 1024 * 1024

internal enum class PortableSetup(val id: String, private val target: (GsmPaths) -> Path) {
    SHORTCUTS("shortcuts", GsmPaths::shortcutsFile),
    HOTKEYS("hotkeys", GsmPaths::hotkeysFile),
    CHAT_TABS("chat-tabs", GsmPaths::chatTabsFile),
    INVENTORY_BUTTONS("inventory-buttons", GsmPaths::inventoryButtonsFile),
    ITEM_FAVOURITES("item-favourites", GsmPaths::itemFavouritesFile),
    WAYPOINT_GROUPS("waypoint-groups", GsmPaths::waypointGroupsFile),
    DUNGEON_WAYPOINTS("dungeon-waypoints", GsmPaths::dungeonWaypointsFile),
    SECRET_ROUTES("secret-routes", GsmPaths::secretRoutesFile);

    fun resolve(paths: GsmPaths): Path = paths.resolveFile(target(paths))

    fun validate(value: JsonElement): JsonElement {
        if (value == JsonNull) return value
        val text = value.toString()
        val empty = try {
            when (this) {
                SHORTCUTS -> ShortcutRegistry.decodeAliases(text).isEmpty()
                HOTKEYS -> HotkeyCodec.decode(text).isEmpty()
                CHAT_TABS -> ChatTabsCodec.decode(text).isEmpty()
                INVENTORY_BUTTONS -> prettyJson.decodeFromString<InventoryButtonFile>(text).buttons.isEmpty()
                ITEM_FAVOURITES -> prettyJson.decodeFromString<Set<String>>(text).all(String::isBlank)
                WAYPOINT_GROUPS -> prettyJson.decodeFromString<WaypointGroupFile>(text).groups.isEmpty()
                DUNGEON_WAYPOINTS -> DungeonWaypointCodec.decodeJson(text).size == 0
                SECRET_ROUTES -> SecretRouteCodec.decode(text).rooms.isEmpty()
            }
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("invalid $id", error)
        }
        return if (empty) JsonNull else value
    }
}

internal data class ConfigShare(val config: JsonObject, val setups: Map<PortableSetup, JsonElement> = emptyMap())

internal data class ConfigChanges(val features: Int, val settings: Int) {
    fun describe(): String {
        if (settings == 0) return "no settings changed"
        val counted = if (settings == 1) "1 setting" else "$settings settings"
        return if (features == 1) "$counted changed" else "$counted changed in $features features"
    }

    companion object {
        fun between(before: JsonObject, after: JsonObject): ConfigChanges {
            val changed = (before.keys + after.keys).map { feature ->
                val old = (before[feature] as? JsonObject).orEmpty()
                val new = (after[feature] as? JsonObject).orEmpty()
                (old.keys + new.keys).count { old[it] != new[it] }
            }
            return ConfigChanges(changed.count { it > 0 }, changed.sum())
        }
    }
}

internal object ConfigShareCodec {
    private const val VERSION = 1
    private const val PREFIX = "GSM1:"
    private const val MAX_DEPTH = 64
    val maxCodeBytes = (MAX_JSON_BYTES + 64 * 1024) * 4 / 3 + PREFIX.length

    fun configObject(text: String): JsonObject =
        parseJson(text) as? JsonObject ?: throw SerializationException("config must be an object")

    fun parseJson(text: String): JsonElement {
        checkDepth(text)
        return prettyJson.parseToJsonElement(text)
    }

    fun encodeCode(share: ConfigShare): String {
        val envelope = buildJsonObject {
            put("v", VERSION)
            put("config", share.config)
            if (share.setups.isNotEmpty()) put("setups", JsonObject(share.setups.mapKeys { it.key.id }))
        }.toString()
        val json = envelope.encodeToByteArray()
        require(json.size <= MAX_JSON_BYTES) { "config is too big" }
        checkDepth(envelope)
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(json) }
        return PREFIX + Base64.getEncoder().encodeToString(bytes.toByteArray())
    }

    fun decode(text: String): ConfigShare {
        require(text.length <= maxCodeBytes) { "config is too big" }
        val input = text.trim()
        require(input.isNotEmpty()) { "config is empty" }
        val root = if (input.startsWith(PREFIX)) {
            configObject(decompress(input))
        } else {
            require(input.encodeToByteArray().size <= MAX_JSON_BYTES) { "config is too big" }
            configObject(input)
        }
        return when {
            root["format"] == JsonPrimitive("gsm-config") -> decodeEnvelope(root, "version", "user")
            root["v"] is JsonPrimitive -> decodeEnvelope(root, "v", "setups")
            else -> ConfigShare(root)
        }
    }

    private fun decodeEnvelope(root: JsonObject, versionKey: String, setupsKey: String): ConfigShare {
        require(root[versionKey] == JsonPrimitive(VERSION)) { "unsupported config share version" }
        val settings = root["config"] as? JsonObject ?: throw IllegalArgumentException("invalid config share")
        val setups = root[setupsKey]?.let { it as? JsonObject ?: throw IllegalArgumentException("invalid saved setups") }
        val sections = setups.orEmpty().map { (id, value) ->
            val section = PortableSetup.entries.firstOrNull { it.id == id }
                ?: throw IllegalArgumentException("unknown saved setup")
            section to section.validate(value)
        }.toMap()
        return ConfigShare(settings, sections)
    }

    private fun decompress(code: String): String = try {
        val compressed = Base64.getDecoder().decode(code.removePrefix(PREFIX))
        val bytes = GZIPInputStream(compressed.inputStream()).use { it.readNBytes(MAX_JSON_BYTES + 1) }
        require(bytes.size <= MAX_JSON_BYTES) { "config is too big" }
        bytes.decodeToString(throwOnInvalidSequence = true)
    } catch (error: IOException) {
        throw IllegalArgumentException("invalid share code", error)
    } catch (error: IllegalArgumentException) {
        throw IllegalArgumentException("invalid share code", error)
    }

    private fun checkDepth(text: String) {
        var depth = 0
        var inString = false
        var escaped = false
        for (character in text) {
            if (inString) {
                when {
                    escaped -> escaped = false
                    character == '\\' -> escaped = true
                    character == '"' -> inString = false
                }
            } else {
                when (character) {
                    '"' -> inString = true
                    '{', '[' -> require(++depth <= MAX_DEPTH) { "config is nested too deeply" }
                    '}', ']' -> depth--
                }
            }
        }
    }
}

internal class ConfigShareStore(private val config: ConfigManager, private val paths: GsmPaths) {
    private data class Snapshot(
        val config: String,
        val profile: String?,
        val setups: Map<PortableSetup, String?>,
        val session: Any? = null,
        val pendingSwitches: String? = null,
        val trackPendingSwitches: Boolean = false,
    )

    private var undoSnapshot: Snapshot? = null
    val undoLeavesProfile: Boolean get() = undoSnapshot?.let { it.profile != config.activeProfile } == true

    fun forgetProfile(id: String): Unit = synchronized(config) {
        undoSnapshot = undoSnapshot?.let { if (it.profile == id) it.copy(profile = null) else it }
    }

    fun export(includeSetups: Boolean): ConfigShare = synchronized(config) {
        val setups = buildMap {
            if (includeSetups) {
                for (section in PortableSetup.entries) {
                    val text = readSetup(section.resolve(paths)) ?: continue
                    val value = section.validate(ConfigShareCodec.parseJson(text))
                    if (value != JsonNull) put(section, value)
                }
            }
        }
        ConfigShare(ConfigShareCodec.configObject(config.exportText()), setups)
    }

    fun import(text: String, beforeApply: (Set<PortableSetup>) -> Unit = {}): Set<PortableSetup> = synchronized(config) {
        val next = ConfigShareCodec.decode(text)
        val sections = next.setups.keys
        beforeApply(sections)
        val files = setupPaths(sections)
        val previous = snapshot(files)
        val setups = next.setups.mapValues { (_, value) -> value.takeUnless { it == JsonNull }?.toString() }
        apply(Snapshot(next.config.toString(), previous.profile, setups), previous, files)
        undoSnapshot = previous
        sections
    }

    fun importFeature(feature: Feature, text: String): ConfigChanges = synchronized(config) {
        val before = export(includeSetups = false).config
        importOverlay(ConfigShare(JsonObject(mapOf(feature.id to FeatureSettingsCodec.decode(feature, text)))))
        ConfigChanges.between(before, export(includeSetups = false).config)
    }

    fun importOverlay(
        overlay: ConfigShare,
        mergeSetup: (PortableSetup, String?, JsonElement) -> JsonElement = { _, _, incoming -> incoming },
        beforeApply: (Set<PortableSetup>) -> Unit = {},
        undoSession: Any? = null,
        pendingSwitches: ((String?) -> String?)? = null,
    ): Set<PortableSetup> = synchronized(config) {
        val sections = overlay.setups.keys
        beforeApply(sections)
        val files = setupPaths(sections)
        val previous = snapshot(files, includePending = pendingSwitches != null)
        val currentConfig = ConfigShareCodec.configObject(previous.config)
        val mergedConfig = LinkedHashMap<String, JsonElement>(currentConfig)
        for ((featureId, element) in overlay.config) {
            val incomingRecord = element as? JsonObject ?: throw IllegalArgumentException("invalid config record")
            val existingRecord = (currentConfig[featureId] as? JsonObject).orEmpty()
            mergedConfig[featureId] = JsonObject(existingRecord + incomingRecord)
        }
        val mergedSetups = sections.associateWith { section ->
            val merged = section.validate(mergeSetup(section, previous.setups.getValue(section), overlay.setups.getValue(section)))
            merged.takeUnless { it == JsonNull }?.toString()
        }
        val nextPending = pendingSwitches?.invoke(previous.pendingSwitches)
        val nextSnapshot = Snapshot(
            config = JsonObject(mergedConfig).toString(),
            profile = previous.profile,
            setups = mergedSetups,
            pendingSwitches = nextPending,
            trackPendingSwitches = pendingSwitches != null,
        )
        apply(nextSnapshot, previous, files)
        val existingUndo = undoSnapshot
        undoSnapshot = if (undoSession != null && existingUndo != null && existingUndo.session === undoSession) {
            val tracked = existingUndo.trackPendingSwitches || previous.trackPendingSwitches
            val savedPending = if (existingUndo.trackPendingSwitches) existingUndo.pendingSwitches else previous.pendingSwitches
            existingUndo.copy(
                setups = previous.setups + existingUndo.setups, pendingSwitches = savedPending, trackPendingSwitches = tracked,
            )
        } else {
            previous.copy(session = undoSession)
        }
        sections
    }

    fun switchProfile(id: String, settings: JsonObject): Unit = synchronized(config) {
        val previous = snapshot(emptyMap())
        apply(Snapshot(settings.toString(), id, emptyMap()), previous, emptyMap())
        undoSnapshot = previous
    }

    fun undo(beforeApply: (Set<PortableSetup>) -> Unit = {}): Set<PortableSetup> = synchronized(config) {
        val next = undoSnapshot ?: throw IllegalArgumentException("no import to undo")
        val sections = next.setups.keys
        beforeApply(sections)
        val files = setupPaths(sections)
        apply(next, snapshot(files, includePending = next.trackPendingSwitches), files)
        undoSnapshot = null
        sections
    }

    private fun setupPaths(sections: Set<PortableSetup>): Map<PortableSetup, Path> = sections.associateWith { it.resolve(paths) }

    private fun readSetup(path: Path): String? {
        val bytes = try {
            Files.newInputStream(path).use { it.readNBytes(MAX_JSON_BYTES + 1) }
        } catch (_: NoSuchFileException) {
            return null
        }
        require(bytes.size <= MAX_JSON_BYTES) { "saved setup is too big" }
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }

    private fun snapshot(files: Map<PortableSetup, Path>, includePending: Boolean = false): Snapshot {
        require(!config.loadFailed) { "reload the config before importing" }
        val setups = files.mapValues { (section, path) ->
            readSetup(path)?.also { section.validate(ConfigShareCodec.parseJson(it)) }
        }
        val pending = if (includePending) readSetup(paths.pendingOldModDisableFile) else null
        return Snapshot(config.exportText(), config.activeProfile, setups, pendingSwitches = pending, trackPendingSwitches = includePending)
    }

    private fun apply(
        next: Snapshot,
        previous: Snapshot,
        files: Map<PortableSetup, Path>,
    ) {
        val written = mutableListOf<PortableSetup>()
        var wrotePending = false
        var savingConfig = false
        try {
            config.importText(next.config)
            config.activeProfile = next.profile
            for ((section, path) in files) {
                JsonFiles.writeOrDelete(path, "gsm-setup-", next.setups.getValue(section))
                written.add(section)
            }
            if (next.trackPendingSwitches) {
                JsonFiles.writeOrDelete(paths.pendingOldModDisableFile, "gsm-pending-", next.pendingSwitches)
                wrotePending = true
            }
            savingConfig = true
            if (!config.save()) throw IOException(config.lastSaveError ?: "couldnt save config")
        } catch (error: Exception) {
            if (wrotePending) {
                restore(error) {
                    JsonFiles.writeOrDelete(paths.pendingOldModDisableFile, "gsm-pending-", previous.pendingSwitches)
                }
            }
            for (section in written.asReversed()) {
                restore(error) {
                    JsonFiles.writeOrDelete(files.getValue(section), "gsm-setup-", previous.setups.getValue(section))
                }
            }
            restore(error) {
                config.importText(previous.config)
                config.activeProfile = previous.profile
                if (savingConfig && !config.save()) throw IOException(config.lastSaveError ?: "couldnt restore config")
            }
            throw error
        }
    }

    private fun restore(error: Exception, action: () -> Unit) {
        try {
            action()
        } catch (restoreError: Exception) {
            error.addSuppressed(restoreError)
        }
    }
}
