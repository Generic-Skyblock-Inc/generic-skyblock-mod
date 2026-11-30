package dev.gsm.core.config

import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.util.JsonFiles
import dev.gsm.util.JsonFiles.prettyJson
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

class ConfigManager @JvmOverloads constructor(
    private val registry: FeatureRegistry,
    path: Path,
    localPath: Path = path.resolveSibling("local").resolve("local.json"),
) {
    private val shared = ConfigFile(path, Scope.SHARED, "config")
    private val local = ConfigFile(localPath, Scope.LOCAL, "local config")

    init {
        require(path.toAbsolutePath().normalize() != localPath.toAbsolutePath().normalize()) {
            "config and local config need separate files"
        }
    }

    private var legacyLocalSettings = emptyMap<String, Map<String, JsonElement>>()
    private var savedRevision: Long? = null
    @Volatile
    var loadFailed = false
        private set
    @Volatile
    var lastSaveError: String? = null
        private set

    @Synchronized
    fun load() {
        val features = registry.features
        val (sharedConfig, localConfig) = try {
            readConfig(shared, features) to readConfig(local, features)
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException && error !is SecurityException) throw error
            loadFailed = true
            lastSaveError = UNREADABLE_CONFIG
            throw error
        }
        applyRecords(features, sharedConfig.records, localConfig.records)
        shared.root = sharedConfig.root
        shared.text = sharedConfig.text
        local.root = localConfig.root
        local.text = localConfig.text
        legacyLocalSettings = buildMap {
            for ((feature, record) in sharedConfig.records) {
                val values = feature.settings.filterIsInstance<Setting<*>>().filter { it.localOnly }.mapNotNull { setting ->
                    record.settings[setting.id]?.let { setting.id to it }
                }.toMap()
                if (values.isNotEmpty()) put(feature.id, values)
            }
        }
        savedRevision = null
        loadFailed = false
        lastSaveError = null
        if (legacyLocalSettings.isNotEmpty()) save()
    }

    @Synchronized
    fun save(): Boolean {
        if (loadFailed) return false
        val revision = registry.configRevision
        val sharedRoot = currentRoot(shared)
        val localRoot = currentRoot(local)
        val stagedLocalRoot = preserveLegacyDefaults(localRoot)
        if (!persist(local, stagedLocalRoot) || !persist(shared, sharedRoot)) return false
        legacyLocalSettings = emptyMap()
        if (stagedLocalRoot != localRoot && !persist(local, localRoot)) return false
        savedRevision = revision
        lastSaveError = null
        return true
    }

    @Synchronized
    internal fun saveIfDirty() {
        if (!loadFailed && (savedRevision != registry.configRevision || lastSaveError != null)) save()
    }

    @Synchronized
    fun exportText(): String {
        val root = currentRoot(shared)
        val features = readFeatures(root)
        val snapshot = root + ("features" to JsonObject(features))
        val needsMarker = features.isNotEmpty() && registry.features.none { it.id in features }
        return prettyJson.encodeToString(JsonObject(if (needsMarker) snapshot + (SNAPSHOT_MARKER to JsonPrimitive(true)) else snapshot))
    }

    @Synchronized
    fun importText(text: String) {
        require(!loadFailed) { "reload the config before importing" }
        val root = prettyJson.parseToJsonElement(text).requireObject("config")
        val savedFeatures = readFeatures(root)
        val features = registry.features
        val recognized = savedFeatures.isEmpty() || features.any { it.id in savedFeatures }
        val marked = !recognized && root[SNAPSHOT_MARKER] == JsonPrimitive(true)
        require("features" in root && (recognized || marked)) {
            "not a gsm config"
        }
        val records = readRecords(features, savedFeatures) { throw SerializationException(it) }
        applyRecords(features, records, localRecords = null)
        shared.root = withoutLocalSettings(if (marked) JsonObject(root - SNAPSHOT_MARKER) else root, features)
        savedRevision = null
    }

    private fun readConfig(file: ConfigFile, features: List<Feature>): LoadedConfig {
        var damagedRecord = false
        val loaded = JsonFiles.readRecoverable(file.path) { content, markCorrupt ->
            val root = prettyJson.parseToJsonElement(content).requireObject(file.label)
            val records = readRecords(features, readFeatures(root)) {
                damagedRecord = true
                markCorrupt()
            }.mapValues { (feature, record) ->
                val invalidSettings = feature.settings.filterIsInstance<Setting<*>>().mapNotNull { setting ->
                    val element = record.settings[setting.id] ?: return@mapNotNull null
                    setting.id.takeUnless { setting.canRestore(prettyJson, element) }
                }
                if (invalidSettings.isEmpty()) record else {
                    damagedRecord = true
                    markCorrupt()
                    record.copy(settings = record.settings - invalidSettings.toSet())
                }
            }
            LoadedConfig(root, content, records)
        }
        if (damagedRecord) logger.warn("Recovered malformed GSM feature records at {}", file.path)
        return loaded ?: LoadedConfig(EMPTY, null, emptyMap())
    }

    private fun readRecords(
        features: List<Feature>, savedFeatures: Map<String, JsonElement>, invalid: (String) -> Unit,
    ): Map<Feature, FeatureConfig> = buildMap {
        for (feature in features) {
            val element = savedFeatures[feature.id] ?: continue
            val record = element as? JsonObject
            if (record == null) {
                invalid("invalid config record for ${feature.id}")
                continue
            }
            val enabled = record["enabled"]
            val flag = (enabled as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
            if (enabled != null && enabled != JsonNull && flag == null) invalid("invalid enabled value for ${feature.id}")
            val settings = record["settings"]
            if (settings != null && settings !is JsonObject) invalid("invalid settings for ${feature.id}")
            put(feature, FeatureConfig(flag, (settings as? JsonObject).orEmpty()))
        }
    }

    private fun applyRecords(
        features: List<Feature>, sharedRecords: Map<Feature, FeatureConfig>, localRecords: Map<Feature, FeatureConfig>?,
    ) {
        for (feature in features) {
            val sharedSettings = sharedRecords[feature]?.settings.orEmpty()
            val localSettings = localRecords?.get(feature)?.settings.orEmpty()
            for (setting in feature.settings.filterIsInstance<Setting<*>>()) {
                if (setting.localOnly && localRecords == null) continue
                val localValue = if (setting.localOnly) localSettings[setting.id] else null
                setting.restore(prettyJson, localValue ?: sharedSettings[setting.id])
            }
        }
        for (feature in features) feature.enabled = sharedRecords[feature]?.enabled ?: feature.defaultEnabled
    }

    private fun withoutLocalSettings(root: JsonObject, features: List<Feature>): JsonObject {
        val snapshot = readFeatures(root).toMutableMap()
        for (feature in features) {
            val record = snapshot[feature.id] as? JsonObject ?: continue
            val settings = record["settings"] as? JsonObject ?: continue
            val localIds = feature.settings.filterIsInstance<Setting<*>>().filter { it.localOnly }.map(SettingEntry::id)
            val filtered = settings - localIds
            if (filtered.size != settings.size) updateRecord(snapshot, feature.id, record, filtered)
        }
        return withFeatures(root, snapshot)
    }

    private fun currentRoot(file: ConfigFile): JsonObject {
        val snapshot = readFeatures(file.root).toSortedMap()
        for (feature in registry.features) {
            val record = (snapshot[feature.id] as? JsonObject).orEmpty().toMutableMap()
            val settings = (record["settings"] as? JsonObject).orEmpty().toMutableMap()
            for (setting in feature.settings.filterIsInstance<Setting<*>>()) {
                settings.remove(setting.id)
                if ((file.scope == Scope.LOCAL) == setting.localOnly) {
                    setting.encodeOverride(prettyJson)?.let { settings[setting.id] = it }
                }
            }
            record.remove("enabled")
            if (file.scope == Scope.SHARED && feature.toggleable && feature.enabled != feature.defaultEnabled) {
                record["enabled"] = JsonPrimitive(feature.enabled)
            }
            updateRecord(snapshot, feature.id, record, settings)
        }
        snapshot.replaceAll { _, value ->
            val record = value as? JsonObject
            val settings = record?.get("settings") as? JsonObject
            if (settings == null) value else JsonObject(record + ("settings" to JsonObject(settings.toSortedMap())))
        }
        return withFeatures(file.root, snapshot)
    }

    private fun preserveLegacyDefaults(localRoot: JsonObject): JsonObject {
        if (legacyLocalSettings.isEmpty()) return localRoot
        val snapshot = readFeatures(localRoot).toSortedMap()
        for (feature in registry.features) {
            val legacy = legacyLocalSettings[feature.id] ?: continue
            val record = (snapshot[feature.id] as? JsonObject).orEmpty()
            val settings = (record["settings"] as? JsonObject).orEmpty().toMutableMap()
            for (setting in feature.settings.filterIsInstance<Setting<*>>()) {
                val oldValue = legacy[setting.id] ?: continue
                if (setting.id in settings) continue
                val defaultValue = setting.encodeDefault(prettyJson)
                if (oldValue != defaultValue) settings[setting.id] = defaultValue
            }
            updateRecord(snapshot, feature.id, record, settings.toSortedMap())
        }
        return withFeatures(localRoot, snapshot)
    }

    private fun persist(file: ConfigFile, root: JsonObject): Boolean {
        try {
            val absent = root.isEmpty() && Files.notExists(file.path, NOFOLLOW_LINKS)
            val content = if (absent || (root.isEmpty() && file.scope == Scope.LOCAL)) {
                null
            } else {
                prettyJson.encodeToString(root)
            }
            if (content != file.text || (content == null && !absent)) {
                JsonFiles.writeOrDelete(file.path, "gsm-", content)
            }
            file.root = root
            file.text = content
        } catch (error: Exception) {
            if (error !is IOException && error !is SecurityException) throw error
            val message = "couldnt save ${file.label}"
            if (lastSaveError != message) logger.warn("Could not save GSM config at ${file.path}", error)
            lastSaveError = message
            return false
        }
        return true
    }

    @Synchronized
    fun migrateRetiredSettings(feature: Feature, migrate: (Map<String, JsonElement>) -> Set<String>): Boolean {
        require(registry[feature.id] === feature)
        if (loadFailed) return false
        val features = readFeatures(shared.root).toMutableMap()
        val record = features[feature.id] as? JsonObject ?: return false
        val settings = record["settings"] as? JsonObject ?: return false
        val declared = feature.settings.mapTo(HashSet(), SettingEntry::id)
        val retired = settings.filterKeys { it !in declared }
        if (retired.isEmpty()) return false
        val migrated = migrate(retired).intersect(retired.keys)
        if (migrated.isEmpty()) return false
        updateRecord(features, feature.id, record, settings - migrated)
        shared.root = withFeatures(shared.root, features)
        savedRevision = null
        return save()
    }

    @Synchronized
    fun resetFeature(feature: Feature) {
        require(registry[feature.id] === feature)
        feature.settings.filterIsInstance<Setting<*>>().forEach { it.reset() }
        feature.enabled = feature.defaultEnabled
    }

    private enum class Scope { SHARED, LOCAL }

    private class ConfigFile(val path: Path, val scope: Scope, val label: String) {
        var root = EMPTY
        var text: String? = null
    }

    private data class LoadedConfig(val root: JsonObject, val text: String?, val records: Map<Feature, FeatureConfig>)

    private data class FeatureConfig(val enabled: Boolean?, val settings: Map<String, JsonElement>)

    private companion object {
        const val UNREADABLE_CONFIG = "config is unreadable, reload it before saving"
        const val SNAPSHOT_MARKER = "gsm_config_snapshot"
        val EMPTY = JsonObject(emptyMap())
        val logger = LoggerFactory.getLogger(ConfigManager::class.java)

        fun readFeatures(root: JsonObject): Map<String, JsonElement> =
            root["features"]?.requireObject("features").orEmpty()

        fun withFeatures(root: JsonObject, features: Map<String, JsonElement>): JsonObject =
            JsonObject(if (features.isEmpty()) root - "features" else root + ("features" to JsonObject(features)))

        fun updateRecord(
            features: MutableMap<String, JsonElement>,
            id: String,
            record: Map<String, JsonElement>,
            settings: Map<String, JsonElement>,
        ) {
            val fields = record - "settings"
            val next = if (settings.isEmpty()) fields else fields + ("settings" to JsonObject(settings))
            if (next.isEmpty()) features.remove(id) else features[id] = JsonObject(next)
        }

        fun JsonElement.requireObject(name: String): JsonObject =
            this as? JsonObject ?: throw SerializationException("$name must be a json object")
    }
}
