package dev.gsm.features.general

import dev.gsm.command.ShortcutRegistry
import dev.gsm.core.config.ConfigManager
import dev.gsm.core.config.GsmPaths
import dev.gsm.features.dungeons.DungeonWaypointCodec
import dev.gsm.features.dungeons.routes.SecretRouteCodec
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
import kotlin.io.path.extension
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.nameWithoutExtension

internal class ConfigPresetStore(private val directory: Path) {
    fun names(): List<String> {
        if (!Files.isDirectory(directory)) return emptyList()
        return directory.listDirectoryEntries().filter { it.extension == "json" && Files.isRegularFile(it) }
            .map { it.nameWithoutExtension }.filter(::isValidName).sorted()
    }

    fun save(name: String, text: String) {
        JsonFiles.writeAtomic(path(name), "gsm-preset-", text)
    }

    fun read(name: String): String = ConfigShareCodec.readFile(path(name))
        ?: throw IllegalArgumentException("no preset ${normalize(name)}")

    fun delete(name: String): Boolean = Files.deleteIfExists(path(name))

    private fun path(name: String): Path = directory.resolve("${normalize(name)}.json")

    companion object {
        const val LEGACY_BACKUP_NAME = "before_import"
        private val validName = Regex("[a-z0-9_-]{1,32}")

        fun normalize(name: String): String {
            val clean = name.trim().lowercase().replace(' ', '_')
            require(clean != LEGACY_BACKUP_NAME) { "preset name is reserved" }
            require(isValidName(clean)) { "preset names use a-z 0-9 _ - and up to 32 chars" }
            return clean
        }

        private fun isValidName(name: String): Boolean = name != LEGACY_BACKUP_NAME && validName.matches(name)
    }
}

internal enum class PortableSetup(val id: String, private val target: (GsmPaths) -> Path) {
    SHORTCUTS("shortcuts", GsmPaths::shortcutsFile),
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

internal data class ConfigShare(val config: JsonObject, val user: Map<PortableSetup, JsonElement> = emptyMap()) {
    fun settingsText(): String = if (config.isEmpty()) """{"features":{}}""" else config.toString()
}

internal object ConfigShareCodec {
    private const val FORMAT = "gsm-config"
    private const val VERSION = 1
    private const val PREFIX = "GSM1:"
    private const val MAX_JSON_BYTES = 4 * 1024 * 1024
    private const val MAX_DEPTH = 64
    private val maxCodeBytes = (MAX_JSON_BYTES + 64 * 1024) * 4 / 3 + PREFIX.length

    fun configObject(text: String): JsonObject =
        parseJson(text) as? JsonObject ?: throw SerializationException("config must be an object")

    fun parseJson(text: String): JsonElement {
        checkDepth(text)
        return prettyJson.parseToJsonElement(text)
    }

    fun encodeJson(share: ConfigShare, prettyPrint: Boolean = true): String {
        val envelope = envelope(share)
        val text = if (prettyPrint) prettyJson.encodeToString(envelope) else envelope.toString()
        checkSize(text.encodeToByteArray(), MAX_JSON_BYTES)
        return text
    }

    fun encodeCode(share: ConfigShare): String {
        val json = envelope(share).toString().encodeToByteArray()
        checkSize(json, MAX_JSON_BYTES)
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(json) }
        return PREFIX + Base64.getEncoder().encodeToString(bytes.toByteArray())
    }

    fun decode(text: String): ConfigShare {
        require(text.length <= maxCodeBytes) { "config is too big" }
        val input = text.trim()
        require(input.isNotEmpty()) { "config is empty" }
        val root = configObject(if (input.startsWith(PREFIX)) decompress(input) else {
            checkSize(input.encodeToByteArray(), MAX_JSON_BYTES)
            input
        })
        if (root["format"] != JsonPrimitive(FORMAT)) return ConfigShare(root)

        require(root["version"] == JsonPrimitive(VERSION)) { "unsupported config share version" }
        val settings = root["config"] as? JsonObject ?: throw IllegalArgumentException("invalid config share")
        val user = root["user"]?.let { it as? JsonObject ?: throw IllegalArgumentException("invalid saved setups") }
        val sections = user.orEmpty().map { (id, value) ->
            val section = PortableSetup.entries.firstOrNull { it.id == id }
                ?: throw IllegalArgumentException("unknown saved setup")
            section to section.validate(value)
        }.toMap()
        return ConfigShare(settings, sections)
    }

    fun readFile(path: Path): String? {
        val bytes = try {
            Files.newInputStream(path).use { it.readNBytes(maxCodeBytes + 1) }
        } catch (_: NoSuchFileException) {
            return null
        }
        checkSize(bytes, maxCodeBytes)
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }

    private fun envelope(share: ConfigShare): JsonObject = buildJsonObject {
        put("format", FORMAT)
        put("version", VERSION)
        put("config", share.config)
        if (share.user.isNotEmpty()) put("user", JsonObject(share.user.mapKeys { it.key.id }))
    }

    private fun decompress(code: String): String = try {
        val compressed = Base64.getDecoder().decode(code.removePrefix(PREFIX))
        val bytes = GZIPInputStream(compressed.inputStream()).use { it.readNBytes(MAX_JSON_BYTES + 1) }
        checkSize(bytes, MAX_JSON_BYTES)
        bytes.decodeToString(throwOnInvalidSequence = true)
    } catch (error: IOException) {
        throw IllegalArgumentException("invalid share code", error)
    } catch (error: IllegalArgumentException) {
        throw IllegalArgumentException("invalid share code", error)
    }

    private fun checkSize(bytes: ByteArray, limit: Int) {
        require(bytes.size <= limit) { "config is too big" }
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
    fun export(includeUser: Boolean): ConfigShare = synchronized(config) {
        val user = if (includeUser) readUser(userPaths(PortableSetup.entries)).filterValues { it != JsonNull } else emptyMap()
        ConfigShare(ConfigShareCodec.configObject(config.exportText()), user)
    }

    fun import(text: String, beforeApply: (Set<PortableSetup>) -> Unit = {}): Set<PortableSetup> = synchronized(config) {
        val next = ConfigShareCodec.decode(text)
        beforeApply(next.user.keys)
        val files = userPaths(next.user.keys)
        val previous = snapshot(files)
        val backup = backupPath()
        val previousBackup = ConfigShareCodec.readFile(backup)
        JsonFiles.writeAtomic(backup, "gsm-before-import-", ConfigShareCodec.encodeJson(previous, prettyPrint = false))
        apply(next, previous, files) { JsonFiles.writeOrDelete(backup, "gsm-before-import-", previousBackup) }
        next.user.keys
    }

    fun undo(beforeApply: (Set<PortableSetup>) -> Unit = {}): Set<PortableSetup> = synchronized(config) {
        val text = ConfigShareCodec.readFile(backupPath()) ?: throw IllegalArgumentException("no import to undo")
        val next = ConfigShareCodec.decode(text)
        beforeApply(next.user.keys)
        val files = userPaths(next.user.keys)
        apply(next, snapshot(files), files)
        next.user.keys
    }

    private fun backupPath(): Path =
        paths.resolveFile(paths.beforeImportFile, paths.presetsDir.resolve("${ConfigPresetStore.LEGACY_BACKUP_NAME}.json"))

    private fun userPaths(sections: Iterable<PortableSetup>): Map<PortableSetup, Path> = sections.associateWith { it.resolve(paths) }

    private fun readUser(files: Map<PortableSetup, Path>): Map<PortableSetup, JsonElement> = files.mapValues { (section, path) ->
        val text = ConfigShareCodec.readFile(path) ?: return@mapValues JsonNull
        section.validate(ConfigShareCodec.parseJson(text))
    }

    private fun snapshot(files: Map<PortableSetup, Path>): ConfigShare {
        require(!config.loadFailed) { "reload the config before importing" }
        return ConfigShare(ConfigShareCodec.configObject(config.exportText()), readUser(files))
    }

    private fun writeUser(path: Path, value: JsonElement) {
        val content = value.takeUnless { it == JsonNull }?.toString()
        JsonFiles.writeOrDelete(path, "gsm-user-setup-", content)
    }

    private fun apply(
        next: ConfigShare,
        previous: ConfigShare,
        files: Map<PortableSetup, Path>,
        restoreBackup: () -> Unit = {},
    ) {
        val written = mutableListOf<PortableSetup>()
        var savingConfig = false
        try {
            config.importText(next.settingsText())
            for ((section, path) in files) {
                writeUser(path, next.user.getValue(section))
                written.add(section)
            }
            savingConfig = true
            if (!config.save()) throw IOException(config.lastSaveError ?: "couldnt save config")
        } catch (error: Exception) {
            for (section in written.asReversed()) {
                restore(error) { writeUser(files.getValue(section), previous.user.getValue(section)) }
            }
            restore(error) {
                config.importText(previous.settingsText())
                if (savingConfig && !config.save()) throw IOException(config.lastSaveError ?: "couldnt restore config")
            }
            if (error.suppressed.isEmpty()) restore(error, restoreBackup)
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
