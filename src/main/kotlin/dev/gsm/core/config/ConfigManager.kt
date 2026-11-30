package dev.gsm.core.config

import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.util.JsonFiles
import dev.gsm.util.JsonFiles.prettyJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

class ConfigManager(private val registry: FeatureRegistry, private val path: Path) {
    private var stored = JsonObject(emptyMap())
    var loadFailed = false
        private set
    var lastSaveError: String? = null
        private set

    fun load() {
        val features = registry.features
        val (next, records) = try {
            JsonFiles.readRecoverable(path) { content, _ ->
                val root = prettyJson.parseToJsonElement(content).requireObject("Config")
                val savedFeatures = readFeatures(root)
                val records = features.associateWith { feature ->
                    savedFeatures[feature.id]?.let { prettyJson.decodeFromJsonElement<FeatureConfig>(it) }
                }
                root to records
            } ?: (JsonObject(emptyMap()) to emptyMap())
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            loadFailed = true
            throw error
        }
        applyRecords(records)
        stored = next
        loadFailed = false
        lastSaveError = null
    }

    fun save(): Boolean {
        if (loadFailed) {
            val message = "Config is unreadable. Reload it before saving."
            if (lastSaveError != message) {
                logger.warn("Skipping save of unreadable GSM config at {}", path)
            }
            lastSaveError = message
            return false
        }
        val next = currentRoot()
        try {
            JsonFiles.writeAtomic(path, "gsm-", prettyJson.encodeToString(next))
        } catch (error: Exception) {
            if (error !is IOException && error !is SecurityException) throw error
            val message = "Could not save config.json"
            if (lastSaveError != message) logger.warn("Could not save GSM config at $path", error)
            lastSaveError = message
            return false
        }
        stored = next
        lastSaveError = null
        return true
    }

    fun exportText(): String = prettyJson.encodeToString(currentRoot())

    fun importText(text: String) {
        val root = prettyJson.parseToJsonElement(text).requireObject("Config")
        val savedFeatures = readFeatures(root)
        require(registry.features.any { it.id in savedFeatures }) { "not a gsm config" }
        val records = registry.features.associateWith { feature ->
            savedFeatures[feature.id]?.let { prettyJson.decodeFromJsonElement<FeatureConfig>(it) }
        }
        applyRecords(records)
        stored = root
    }

    private fun applyRecords(records: Map<Feature, FeatureConfig?>) {
        for (feature in registry.features) {
            val record = records[feature]
            for (setting in feature.settings.filterIsInstance<Setting<*>>()) {
                setting.restore(prettyJson, record?.settings?.get(setting.id))
            }
            feature.enabled = record?.enabled ?: feature.defaultEnabled
        }
    }

    private fun currentRoot(): JsonObject {
        val snapshot = readFeatures(stored).toSortedMap()
        for (feature in registry.features) {
            val record = (snapshot[feature.id] as? JsonObject).orEmpty().toMutableMap()
            val settings = (record["settings"] as? JsonObject).orEmpty().toMutableMap()
            for (setting in feature.settings.filterIsInstance<Setting<*>>()) {
                settings[setting.id] = setting.encode(prettyJson)
            }
            record["enabled"] = JsonPrimitive(feature.enabled)
            if (settings.isNotEmpty() || "settings" in record) record["settings"] = JsonObject(settings)
            snapshot[feature.id] = JsonObject(record)
        }
        snapshot.replaceAll { _, value ->
            val record = value as? JsonObject
            val settings = record?.get("settings") as? JsonObject
            if (settings == null) value else JsonObject(record + ("settings" to JsonObject(settings.toSortedMap())))
        }
        return JsonObject(stored + ("features" to JsonObject(snapshot)))
    }

    fun migrateRetiredSettings(feature: Feature, migrate: (Map<String, JsonElement>) -> Set<String>): Boolean {
        require(registry[feature.id] === feature)
        if (loadFailed) return false
        val features = readFeatures(stored)
        val record = features[feature.id] as? JsonObject ?: return false
        val settings = record["settings"] as? JsonObject ?: return false
        val declared = feature.settings.mapTo(HashSet(), SettingEntry::id)
        val retired = settings.filterKeys { it !in declared }
        if (retired.isEmpty()) return false
        val migrated = migrate(retired).intersect(retired.keys)
        if (migrated.isEmpty()) return false
        val nextRecord = JsonObject(record + ("settings" to JsonObject(settings - migrated)))
        stored = JsonObject(stored + ("features" to JsonObject(features + (feature.id to nextRecord))))
        return save()
    }

    fun resetFeature(feature: Feature) {
        require(registry[feature.id] === feature)
        feature.settings.filterIsInstance<Setting<*>>().forEach { it.reset() }
        feature.enabled = feature.defaultEnabled
    }

    private companion object {
        val logger = LoggerFactory.getLogger(ConfigManager::class.java)

        fun readFeatures(root: JsonObject): Map<String, JsonElement> =
            root["features"]?.requireObject("Features").orEmpty()

        fun JsonElement.requireObject(name: String): JsonObject =
            this as? JsonObject ?: throw SerializationException("$name must be a JSON object")
    }

    @Serializable
    private data class FeatureConfig(val enabled: Boolean? = null, val settings: Map<String, JsonElement> = emptyMap())
}
