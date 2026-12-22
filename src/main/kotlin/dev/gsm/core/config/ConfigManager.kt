package dev.gsm.core.config

import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.util.JsonFiles
import dev.gsm.util.JsonFiles.prettyJson
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

class ConfigManager @JvmOverloads constructor(
    private val registry: FeatureRegistry,
    path: Path,
    localPath: Path = path.resolveSibling("local.json"),
    private val moves: ConfigMoves = ConfigMoves.none,
) {
    private val shared = ConfigFile(path, Scope.SHARED, "config")
    private val local = ConfigFile(localPath, Scope.LOCAL, "local config")
    private val paths = GsmPaths(path.toAbsolutePath().parent)

    init {
        require(path.toAbsolutePath().normalize() != localPath.toAbsolutePath().normalize()) {
            "config and local config need separate files"
        }
    }

    private var loadedSharedRaw: Map<String, JsonObject> = emptyMap()
    private var sharedLocalSettings: Map<Feature, List<Setting<*>>> = emptyMap()
    private var savedRevision: Long? = null
    @Volatile
    var loadFailed = false
        private set
    @Volatile
    var lastSaveError: String? = null
        private set
    @Volatile
    internal var activeProfile: String? = null

    @Synchronized
    @JvmOverloads
    fun load(migrate: () -> Unit = {}) {
        val features = registry.features
        try {
            val sharedConfig = readConfig(shared.path, shared.label, features, restoreOldDefaults = true)
            val localConfig = readConfig(paths.resolveFile(local.path), local.label, features, restoreOldDefaults = false)
            applyRecords(features, sharedConfig.records, localConfig.records)
            activeProfile = sharedConfig.profile
            shared.text = sharedConfig.text
            local.text = localConfig.text
            loadedSharedRaw = sharedConfig.records.entries.associate { (feature, record) -> feature.id to record.settings }
            sharedLocalSettings = buildMap {
                for ((feature, record) in sharedConfig.records) {
                    val settings = feature.settings.filterIsInstance<Setting<*>>().filter { it.localOnly && it.id in record.settings }
                    if (settings.isNotEmpty()) put(feature, settings)
                }
            }
            savedRevision = null
            loadFailed = false
            lastSaveError = null
            migrate()
            if (sharedLocalSettings.isNotEmpty()) save()
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException && error !is SecurityException) throw error
            loadFailed = true
            lastSaveError = UNREADABLE_CONFIG
            throw error
        }
    }

    @Synchronized
    fun save(): Boolean {
        if (loadFailed) return false
        val revision = registry.configRevision
        val sharedRoot = withActiveProfile(sharedRoot(keepEmpty = false))
        val localRoot = currentRoot(Scope.LOCAL)
        val stagedLocal = stageLocalDefaults(localRoot)
        if (!persist(local, stagedLocal) || !persist(shared, sharedRoot)) return false
        loadedSharedRaw = emptyMap()
        sharedLocalSettings = emptyMap()
        if (stagedLocal != localRoot && !persist(local, localRoot)) return false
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
        val root = sharedRoot(keepEmpty = true)
        val released = registry.features.map(Feature::id).filterNot(moves.introduced::contains)
        val anchor = released.minOrNull()?.takeIf { root.isNotEmpty() && root.keys.none(released::contains) }
        return prettyJson.encodeToString(if (anchor == null) root else JsonObject(mapOf(anchor to JsonObject(emptyMap())) + root))
    }

    @Synchronized
    fun importText(text: String) {
        require(!loadFailed) { "reload the config before importing" }
        val file = prettyJson.parseToJsonElement(text).requireObject("config")
        val root = withoutMarkers(file)
        val features = registry.features
        val rawFeatures = readFeatures(root, features)
        val savedFeatures = moves.apply(rawFeatures, savedRevision(file))
        require(root.isEmpty() || (savedFeatures !== root && root.size == 1 && savedFeatures.isEmpty()) ||
            features.any { it.id in savedFeatures }) {
            "not a gsm config"
        }
        val restored = withOldDefaults(file, savedFeatures, emptyIsFresh = false)
        val records = readRecords(features, restored) { throw SerializationException(it) }
        applyRecords(features, records, localRecords = null)
        savedRevision = null
    }

    private fun readConfig(path: Path, label: String, features: List<Feature>, restoreOldDefaults: Boolean): LoadedConfig {
        var damagedRecord = false
        val loaded = JsonFiles.readRecoverable(path) { content, markCorrupt ->
            val file = prettyJson.parseToJsonElement(content).requireObject(label)
            if (isNewer(file)) {
                logger.warn("{} was saved by a newer GSM version, keeping a copy of it next to {}", label, path)
                markCorrupt()
            }
            val rawFeatures = readFeatures(withoutMarkers(file), features)
            val savedFeatures = moves.apply(rawFeatures, if (restoreOldDefaults && rawFeatures.isNotEmpty()) savedRevision(file) else Int.MAX_VALUE)
            val restored = if (restoreOldDefaults) withOldDefaults(file, savedFeatures, emptyIsFresh = true) else savedFeatures
            val records = readRecords(features, restored) {
                damagedRecord = true
                markCorrupt()
            }
            LoadedConfig(content, records, (file[ACTIVE_PROFILE] as? JsonPrimitive)?.takeIf { it.isString }?.content)
        }
        if (damagedRecord) logger.warn("Recovered malformed GSM feature records at {}", path)
        return loaded ?: LoadedConfig(null, emptyMap(), null)
    }

    internal fun isNewer(file: JsonObject): Boolean = savedRevision(file) > moves.defaultsRevision

    private fun savedRevision(file: JsonObject): Int =
        (file[DEFAULTS_REVISION] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: 0

    private fun withOldDefaults(file: JsonObject, savedFeatures: JsonObject, emptyIsFresh: Boolean): JsonObject {
        if (emptyIsFresh && savedFeatures.isEmpty()) return savedFeatures
        return moves.restoreOldDefaults(savedFeatures, savedRevision(file))
    }

    private fun readRecords(
        features: List<Feature>, savedFeatures: JsonObject, invalid: (String) -> Unit,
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
            if (enabled != null && flag == null) invalid("invalid enabled value for ${feature.id}")
            val declared = feature.settings.filterIsInstance<Setting<*>>()
            val nested = record["settings"].takeUnless { declared.any { it.id == "settings" } }
            if (nested != null && nested !is JsonObject) invalid("invalid settings for ${feature.id}")
            val direct = if (nested == null) record - "enabled" else record - "enabled" - "settings"
            val settings = JsonObject((nested as? JsonObject).orEmpty() + direct)
            for (setting in declared) {
                val value = settings[setting.id] ?: continue
                if (!setting.canRestore(prettyJson, value)) invalid("invalid setting ${setting.id} for ${feature.id}")
            }
            put(feature, FeatureConfig(flag, settings))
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
                val localValue = if (setting.localOnly) {
                    localSettings[setting.id]?.takeIf { setting.canRestore(prettyJson, it) }
                } else {
                    null
                }
                setting.restore(prettyJson, localValue ?: sharedSettings[setting.id])
            }
        }
        for (feature in features) feature.enabled = sharedRecords[feature]?.enabled ?: feature.defaultEnabled
    }

    private fun sharedRoot(keepEmpty: Boolean): JsonObject {
        val root = currentRoot(Scope.SHARED)
        if (moves.defaultsRevision == 0 || (root.isEmpty() && !keepEmpty)) return root
        return JsonObject(root + (DEFAULTS_REVISION to JsonPrimitive(moves.defaultsRevision)))
    }

    private fun withActiveProfile(root: JsonObject): JsonObject {
        val profile = activeProfile ?: return root
        return JsonObject(root + (ACTIVE_PROFILE to JsonPrimitive(profile)))
    }

    private fun currentRoot(scope: Scope): JsonObject = JsonObject(buildMap {
        for (feature in registry.features.sortedBy(Feature::id)) {
            val record = buildMap {
                if (scope == Scope.SHARED && feature.toggleable && feature.enabled != feature.defaultEnabled) {
                    put("enabled", JsonPrimitive(feature.enabled))
                }
                for (setting in feature.settings.filterIsInstance<Setting<*>>().sortedBy(SettingEntry::id)) {
                    if ((scope == Scope.LOCAL) != setting.localOnly) continue
                    setting.encodeOverride(prettyJson)?.let { put(setting.id, it) }
                }
            }
            if (record.isNotEmpty()) put(feature.id, JsonObject(record))
        }
    })

    private fun stageLocalDefaults(root: JsonObject): JsonObject {
        if (sharedLocalSettings.isEmpty()) return root
        val staged = root.toMutableMap()
        for ((feature, settings) in sharedLocalSettings) {
            val record = (root[feature.id] as? JsonObject).orEmpty().toMutableMap()
            for (setting in settings) {
                if (setting.id in record) continue
                val default = setting.encodeDefault(prettyJson)
                val legacy = loadedSharedRaw[feature.id]?.get(setting.id) ?: continue
                if (legacy != default && setting.canRestore(prettyJson, legacy)) record[setting.id] = default
            }
            if (record.isNotEmpty()) staged[feature.id] = JsonObject(record)
        }
        return JsonObject(staged)
    }

    private fun persist(file: ConfigFile, root: JsonObject): Boolean {
        try {
            val retainEmptyLocal = root.isEmpty() && file.scope == Scope.LOCAL && paths.hasLegacyLocalConfig(file.path)
            val absent = root.isEmpty() && Files.notExists(file.path, NOFOLLOW_LINKS)
            val content = if (!retainEmptyLocal && (absent || (root.isEmpty() && file.scope == Scope.LOCAL))) {
                null
            } else {
                prettyJson.encodeToString(root)
            }
            if (content != file.text || (content == null && !absent)) {
                JsonFiles.writeOrDelete(file.path, "gsm-", content)
            }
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

    fun migrateRetiredSettings(feature: Feature, migrate: (Map<String, JsonElement>) -> Set<String>): Boolean =
        migrateRetiredSettings(listOf(RetiredMigration(feature, migrate)))

    @Synchronized
    fun migrateRetiredSettings(migrations: List<RetiredMigration>): Boolean {
        if (loadFailed) return false
        var migrated = false
        for ((feature, migrate) in migrations) {
            require(registry[feature.id] === feature)
            val settings = loadedSharedRaw[feature.id] ?: continue
            val declared = feature.settings.mapTo(HashSet(), SettingEntry::id)
            val retired = settings.filterKeys { it !in declared }
            if (retired.isNotEmpty() && migrate(retired).any { it in retired }) migrated = true
        }
        if (!migrated) return false
        savedRevision = null
        return save()
    }

    @Synchronized
    fun resetFeature(feature: Feature) {
        require(registry[feature.id] === feature)
        feature.settings.filterIsInstance<Setting<*>>().forEach { it.reset() }
        feature.enabled = feature.defaultEnabled
    }

    data class RetiredMigration(val feature: Feature, val migrate: (Map<String, JsonElement>) -> Set<String>)

    private enum class Scope { SHARED, LOCAL }

    private class ConfigFile(val path: Path, val scope: Scope, val label: String) {
        var text: String? = null
    }

    private data class LoadedConfig(val text: String?, val records: Map<Feature, FeatureConfig>, val profile: String?)
    private data class FeatureConfig(val enabled: Boolean?, val settings: JsonObject)

    private companion object {
        const val UNREADABLE_CONFIG = "config is unreadable, reload it before saving"
        const val DEFAULTS_REVISION = "_defaults"
        const val ACTIVE_PROFILE = "_profile"
        val logger = LoggerFactory.getLogger(ConfigManager::class.java)

        fun withoutMarkers(file: JsonObject): JsonObject = JsonObject(file - DEFAULTS_REVISION - ACTIVE_PROFILE)

        fun readFeatures(root: JsonObject, features: List<Feature>): JsonObject =
            if ("features" in root && features.none { it.id == "features" }) root.getValue("features").requireObject("features") else root

        fun JsonElement.requireObject(name: String): JsonObject =
            this as? JsonObject ?: throw SerializationException("$name must be a json object")
    }
}
