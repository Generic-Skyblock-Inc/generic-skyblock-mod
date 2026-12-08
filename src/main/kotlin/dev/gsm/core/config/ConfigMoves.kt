package dev.gsm.core.config

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

class ConfigMoves private constructor(private val sources: List<Source>) {
    fun apply(features: JsonObject): JsonObject {
        val saved = sources.filter { features[it.feature] is JsonObject }
        if (saved.isEmpty()) return features
        val merged = saved.flatMapTo(HashSet()) { source ->
            source.mergedTargets(OldRecord(features.getValue(source.feature) as JsonObject, source.enabledByDefault))
        }
        val moved = LinkedHashMap<String, MutableMap<String, JsonElement>>()
        for (source in sources) {
            val present = source in saved
            val old = OldRecord(features[source.feature] as? JsonObject ?: JsonObject(emptyMap()), source.enabledByDefault)
            for (step in source.steps) {
                if ((!present || source.live && step.gated) && step.to !in merged) continue
                val value = step.value(old) ?: continue
                val target = features[step.to]
                if (target != null && target !is JsonObject) continue
                val kept = (target as? JsonObject).orEmpty()
                if (step.key in kept || step.key in (kept[SETTINGS] as? JsonObject).orEmpty()) continue
                moved.getOrPut(step.to) { LinkedHashMap() }.merge(step.key, value) { first, second ->
                    when {
                        step.key == ENABLED -> JsonPrimitive(first == ON || second == ON)
                        step.unioned -> JsonArray(((first as JsonArray) + (second as JsonArray)).distinct())
                        else -> first
                    }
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

        fun fromLive(feature: String, enabledByDefault: Boolean, configure: Source.() -> Unit) {
            sources += Source(feature, enabledByDefault, live = true).apply(configure)
        }
    }

    class Source internal constructor(
        internal val feature: String, internal val enabledByDefault: Boolean, internal val live: Boolean = false,
    ) {
        internal val steps = mutableListOf<Step>()
        internal val retired: Boolean get() = !live && steps.any(Step::gated)

        internal fun mergedTargets(old: OldRecord): List<String> = when {
            retired -> steps.map(Step::to)
            live -> steps.filter { it.gated && it.copied != null && it.copied in old.settings }.map(Step::to)
            else -> emptyList()
        }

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
            steps += Step(to, ENABLED, gated = true) { JsonPrimitive(it.on(id, default)) }
        }

        fun gatedToggle(id: String, default: Boolean, to: String, renamed: String = id) {
            require(renamed != ENABLED)
            steps += Step(to, renamed, gated = true) { JsonPrimitive(it.on(id, default)) }
        }

        fun gatedOff(id: String, default: Boolean, to: String, renamed: String = id) = gatedWhen(false, id, default, to, renamed)

        fun gatedOn(id: String, default: Boolean, to: String, renamed: String = id) = gatedWhen(true, id, default, to, renamed)

        private fun gatedWhen(moved: Boolean, id: String, default: Boolean, to: String, renamed: String) {
            require(renamed != ENABLED)
            steps += Step(to, renamed, gated = true) { old -> JsonPrimitive(moved).takeIf { old.on(id, default) == moved } }
        }

        fun gatedSetting(id: String, default: JsonElement, to: String) {
            steps += Step(to, id, gated = true, copied = id) { old -> (old.settings[id] ?: default).takeIf { old.enabled } }
        }

        fun gatedSelection(to: String, key: String, vararg entries: String) =
            selection(to, key, entries, copied = null, OldRecord::enabled)

        fun toggleToSelection(id: String, default: Boolean, to: String, key: String, vararg entries: String) =
            selection(to, key, entries, copied = id) { it.on(id, default) }

        private fun selection(
            to: String, key: String, entries: Array<out String>, copied: String?, selects: (OldRecord) -> Boolean,
        ) {
            require(key != ENABLED)
            val selected = JsonArray(entries.map(::JsonPrimitive))
            steps += Step(to, key, gated = true, copied = copied, unioned = true) { old -> selected.takeIf { selects(old) } }
        }
    }

    internal class Step(
        val to: String, val key: String, val gated: Boolean, val copied: String? = null, val unioned: Boolean = false,
        val value: (OldRecord) -> JsonElement?,
    )

    internal class OldRecord(record: JsonObject, enabledByDefault: Boolean) {
        val settings: Map<String, JsonElement> = (record[SETTINGS] as? JsonObject).orEmpty() + (record - ENABLED - SETTINGS)
        val enabled: Boolean = (record[ENABLED] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: enabledByDefault

        fun on(id: String, default: Boolean): Boolean =
            enabled && ((settings[id] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: default)
    }

    companion object {
        private const val ENABLED = "enabled"
        private const val SETTINGS = "settings"
        private val ON = JsonPrimitive(true)
        val none = ConfigMoves(emptyList())

        fun build(configure: Builder.() -> Unit): ConfigMoves = ConfigMoves(Builder().apply(configure).sources.toList())
    }
}
