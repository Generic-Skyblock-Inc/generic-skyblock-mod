package dev.gsm.core.config

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

class ConfigMoves private constructor(private val sources: List<Source>) {
    fun apply(features: JsonObject): JsonObject {
        val saved = sources.filter { features[it.feature] is JsonObject }
        if (saved.isEmpty()) return features
        val merged = saved.filter(Source::retired).flatMapTo(HashSet()) { source -> source.steps.map(Step::to) }
        val moved = LinkedHashMap<String, MutableMap<String, JsonElement>>()
        for (source in sources) {
            val present = source in saved
            val old = OldRecord(features[source.feature] as? JsonObject ?: JsonObject(emptyMap()), source.enabledByDefault)
            for (step in source.steps) {
                if (!present && step.to !in merged) continue
                val value = step.value(old) ?: continue
                val target = features[step.to]
                if (target != null && target !is JsonObject) continue
                val kept = (target as? JsonObject).orEmpty()
                if (step.key in kept || step.key in (kept[SETTINGS] as? JsonObject).orEmpty()) continue
                moved.getOrPut(step.to) { LinkedHashMap() }.merge(step.key, value) { first, second ->
                    if (step.key == ENABLED) JsonPrimitive(first == ON || second == ON) else first
                }
            }
        }
        if (moved.isEmpty()) return features
        return JsonObject(features + moved.mapValues { (feature, values) ->
            JsonObject((features[feature] as? JsonObject).orEmpty() + values)
        })
    }

    internal val retiredFeatures: Set<String> get() = sources.filter(Source::retired).mapTo(LinkedHashSet(), Source::feature)
    internal val copiedSettings: List<Pair<String, String>> get() = sources.flatMap { source ->
        source.steps.mapNotNull { step -> step.copied?.let { source.feature to it } }
    }
    internal val targets: Map<String, Set<String>> get() = sources.flatMap(Source::steps).groupBy(Step::to) { it.key }
        .mapValues { (_, keys) -> keys.filterTo(LinkedHashSet()) { it != ENABLED } }

    class Builder internal constructor() {
        internal val sources = mutableListOf<Source>()

        fun from(feature: String, enabledByDefault: Boolean, configure: Source.() -> Unit) {
            sources += Source(feature, enabledByDefault).apply(configure)
        }
    }

    class Source internal constructor(internal val feature: String, internal val enabledByDefault: Boolean) {
        internal val steps = mutableListOf<Step>()
        internal val retired: Boolean get() = steps.any(Step::gated)

        fun feature(to: String) {
            steps += Step(to, ENABLED, gated = true) { JsonPrimitive(it.enabled) }
        }

        fun setting(id: String, to: String, renamed: String = id) {
            require(renamed != ENABLED)
            steps += Step(to, renamed, gated = false, copied = id) { it.settings[id] }
        }

        fun settings(to: String, vararg ids: String) {
            ids.forEach { setting(it, to) }
        }

        fun toggleToFeature(id: String, default: Boolean, to: String) {
            steps += Step(to, ENABLED, gated = true) { JsonPrimitive(it.enabled && it.toggle(id, default)) }
        }

        fun gatedToggle(id: String, default: Boolean, to: String, renamed: String = id) {
            require(renamed != ENABLED)
            steps += Step(to, renamed, gated = true) { JsonPrimitive(it.enabled && it.toggle(id, default)) }
        }
    }

    internal class Step(
        val to: String, val key: String, val gated: Boolean, val copied: String? = null, val value: (OldRecord) -> JsonElement?,
    )

    internal class OldRecord(record: JsonObject, enabledByDefault: Boolean) {
        val settings: Map<String, JsonElement> = (record[SETTINGS] as? JsonObject).orEmpty() + (record - ENABLED - SETTINGS)
        val enabled: Boolean = (record[ENABLED] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: enabledByDefault

        fun toggle(id: String, default: Boolean): Boolean =
            (settings[id] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: default
    }

    companion object {
        private const val ENABLED = "enabled"
        private const val SETTINGS = "settings"
        private val ON = JsonPrimitive(true)
        val none = ConfigMoves(emptyList())

        fun build(configure: Builder.() -> Unit): ConfigMoves = ConfigMoves(Builder().apply(configure).sources.toList())
    }
}
