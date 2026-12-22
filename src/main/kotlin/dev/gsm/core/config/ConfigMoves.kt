package dev.gsm.core.config

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

class ConfigMoves private constructor(private val stages: List<List<Source>>, internal val defaults: List<DefaultChange>) {
    val defaultsRevision: Int = maxOf(
        defaults.maxOfOrNull(DefaultChange::revision) ?: 0,
        stages.flatten().maxOfOrNull(Source::retiredAt) ?: 0,
    )

    fun apply(features: JsonObject, savedRevision: Int = Int.MAX_VALUE): JsonObject =
        stages.fold(features) { current, sources -> applyStage(current, sources, savedRevision) }

    private fun applyStage(features: JsonObject, sources: List<Source>, savedRevision: Int): JsonObject {
        val saved = sources.filter {
            features[it.feature] is JsonObject ||
                (it.retired && it.enabledByDefault && savedRevision < it.retiredAt && features.isNotEmpty() && it.feature !in features)
        }
        if (saved.isEmpty()) return features
        fun record(source: Source, merged: Boolean = false, turnedOn: Boolean = false) = OldRecord(
            features[source.feature] as? JsonObject ?: JsonObject(emptyMap()), source.enabledByDefault, merged, turnedOn,
        )
        val merged = saved.flatMapTo(HashSet()) { source -> source.mergedTargets(record(source)) }
        val switchedOn = saved.flatMapTo(HashSet()) { source ->
            val old = record(source)
            source.steps.filter { it.key == ENABLED && (source.retired || it.to in merged) && it.value(old) == ON }.map(Step::to)
        }
        val turnedOn = sources.filter { it.turnsOnForMerges && it.feature in switchedOn && !record(it).enabled }
            .mapTo(HashSet(), Source::feature)
        val claimed = sources.flatMap { source -> source.steps.filter(Step::claims).map { it.to to it.key } }.toSet() +
            turnedOn.map { it to ENABLED }
        val moved = LinkedHashMap<String, MutableMap<String, JsonElement>>()
        for (source in sources) {
            val present = source in saved
            val old = record(source, source.feature in merged, source.feature in turnedOn)
            for (step in source.steps) {
                if ((!present || source.live && step.gated) && step.to !in merged) continue
                val value = step.value(old) ?: continue
                val target = features[step.to]
                if (target != null && target !is JsonObject) continue
                val kept = (target as? JsonObject).orEmpty()
                if ((step.to to step.key) !in claimed && (step.key in kept || step.key in (kept[SETTINGS] as? JsonObject).orEmpty())) continue
                moved.getOrPut(step.to) { LinkedHashMap() }.merge(step.key, value) { first, second ->
                    when {
                        step.key == ENABLED -> JsonPrimitive(first == ON || second == ON)
                        step.unioned -> JsonArray(((first as JsonArray) + (second as JsonArray)).distinct())
                        else -> first
                    }
                }
            }
        }
        return withValues(features, moved)
    }

    fun restoreOldDefaults(features: JsonObject, savedRevision: Int): JsonObject {
        val missing = LinkedHashMap<String, MutableMap<String, JsonElement>>()
        for (change in defaults.sortedBy(DefaultChange::revision)) {
            if (change.revision <= savedRevision) continue
            val record = features[change.feature]
            if (record != null && record !is JsonObject) continue
            val kept = (record as? JsonObject).orEmpty()
            if (change.key in kept || change.key in (kept[SETTINGS] as? JsonObject).orEmpty()) continue
            missing.getOrPut(change.feature) { LinkedHashMap() }.putIfAbsent(change.key, change.old)
        }
        return withValues(features, missing)
    }

    private fun withValues(features: JsonObject, values: Map<String, Map<String, JsonElement>>): JsonObject {
        if (values.isEmpty()) return features
        return JsonObject(features + values.mapValues { (feature, added) ->
            JsonObject((features[feature] as? JsonObject).orEmpty() + added)
        })
    }

    internal val retiredFeatures: Set<String> get() = stages.flatten().filter(Source::retired).mapTo(LinkedHashSet(), Source::feature)
    internal val copiedSettings: List<Pair<String, String>> get() = stages.flatten().flatMap { source ->
        source.steps.mapNotNull { step -> step.copied?.let { source.feature to it } }
    }
    internal val introduced: Set<String> get() {
        val known = stages.flatten().mapTo(HashSet(), Source::feature) + stages.dropLast(1).flatten().flatMap { it.steps.map(Step::to) }
        return stages.lastOrNull().orEmpty().flatMap(Source::steps).map(Step::to).filterTo(LinkedHashSet()) { it !in known }
    }
    internal val targets: Map<String, Set<String>> get() {
        val reached = LinkedHashMap<String, MutableSet<String>>()
        for (sources in stages) {
            for (source in sources) {
                if (source.retired) reached.remove(source.feature)
                (source.steps.mapNotNull(Step::copied) + source.dropped).forEach { reached[source.feature]?.remove(it) }
            }
            for (step in sources.flatMap(Source::steps)) {
                val keys = reached.getOrPut(step.to) { LinkedHashSet() }
                if (step.key != ENABLED && step.declared) keys += step.key
            }
        }
        return reached
    }

    class Builder internal constructor() {
        internal val stages = mutableListOf<List<Source>>()
        internal val sources = mutableListOf<Source>()
        internal val defaults = mutableListOf<DefaultChange>()

        fun stage(configure: Builder.() -> Unit) {
            closeStage()
            configure()
            closeStage()
        }

        internal fun closeStage() {
            if (sources.isEmpty()) return
            stages += sources.toList()
            sources.clear()
        }

        fun changedDefault(revision: Int, feature: String, key: String, old: JsonElement) {
            require(revision > 0 && key != SETTINGS)
            defaults += DefaultChange(revision, feature, key, old)
        }

        fun from(feature: String, enabledByDefault: Boolean, retiredAt: Int = 0, configure: Source.() -> Unit) {
            sources += Source(feature, enabledByDefault, retiredAt = retiredAt).apply(configure)
        }

        fun fromLive(feature: String, enabledByDefault: Boolean, configure: Source.() -> Unit) {
            sources += Source(feature, enabledByDefault, live = true).apply(configure)
        }
    }

    class Source internal constructor(
        internal val feature: String, internal val enabledByDefault: Boolean, internal val live: Boolean = false,
        internal val retiredAt: Int = 0,
    ) {
        internal val steps = mutableListOf<Step>()
        internal val dropped = mutableSetOf<String>()
        internal var turnsOnForMerges = false
            private set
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

        fun dropped(vararg ids: String) {
            dropped += ids
        }

        fun toggleToFeature(id: String, default: Boolean, to: String) {
            steps += Step(to, ENABLED, gated = true, copied = id) { JsonPrimitive(it.on(id, default)) }
        }

        fun featureToToggle(to: String, key: String) {
            require(key != ENABLED)
            steps += Step(to, key, gated = true) { JsonPrimitive(it.enabled) }
        }

        fun turnsOn(to: String, key: String, id: String? = null) {
            require(key != ENABLED)
            steps += Step(to, key, gated = true, claims = true) { old -> ON.takeIf { if (id == null) old.enabled else old.on(id, default = false) } }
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

        fun ownTogglesToList(key: String, vararg toggles: ListedToggle, always: List<String> = emptyList()) {
            require(key != ENABLED && live)
            turnsOnForMerges = true
            fun listed(old: OldRecord) = !old.turnedOn && (old.merged || toggles.any { it.id in old.settings })
            fun entries(old: OldRecord, entry: String, on: Boolean) = when {
                old.turnedOn -> JsonArray(emptyList())
                !listed(old) -> null
                else -> JsonArray(listOfNotNull(JsonPrimitive(entry).takeIf { on }))
            }
            for (toggle in toggles) {
                steps += Step(feature, key, gated = false, copied = toggle.id, unioned = true) { old ->
                    entries(old, toggle.entry, old.switchedOn(toggle.id, toggle.default))
                }
            }
            for (entry in always) steps += Step(feature, key, gated = false, unioned = true) { old -> entries(old, entry, on = true) }
        }

        fun toggleIntoChoice(id: String, default: Boolean, key: String, current: String, swapped: Map<String, String>) {
            require(key != ENABLED && live)
            steps += Step(feature, key, gated = false, copied = id, claims = true) { old ->
                val choice = (old.settings[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: current
                JsonPrimitive(swapped[choice] ?: choice).takeIf { old.switchedOn(id, default) }
            }
        }

        fun splitEntry(key: String, entry: String, parts: List<String>) {
            require(key != ENABLED && live)
            val whole = JsonPrimitive(entry)
            steps += Step(feature, key, gated = false, claims = true) { old ->
                (old.settings[key] as? JsonArray)?.takeIf { whole in it }?.let { picked ->
                    JsonArray(picked.flatMap { if (it == whole) parts.map(::JsonPrimitive) else listOf(it) }.distinct())
                }
            }
        }

        fun offWhenMergedOn(id: String, off: JsonElement = JsonPrimitive(false)) {
            require(id != ENABLED && live)
            turnsOnForMerges = true
            steps += Step(feature, id, gated = false, claims = true) { old -> off.takeIf { old.turnedOn } }
        }

        fun keepsList(key: String, default: List<String>) {
            require(key != ENABLED && live)
            turnsOnForMerges = true
            val untouched = JsonArray(default.map(::JsonPrimitive))
            steps += Step(feature, key, gated = false, unioned = true, claims = true) { old ->
                when {
                    !old.merged -> null
                    old.turnedOn -> JsonArray(emptyList())
                    else -> old.settings[key] as? JsonArray ?: untouched
                }
            }
        }

        internal fun handedOver(to: String, key: String, value: (Map<String, JsonElement>) -> JsonElement) {
            steps += Step(to, key, gated = true, declared = false) { old -> value(old.settings).takeIf { old.enabled } }
        }

        private fun selection(
            to: String, key: String, entries: Array<out String>, copied: String?, selects: (OldRecord) -> Boolean,
        ) {
            require(key != ENABLED)
            val selected = JsonArray(entries.map(::JsonPrimitive))
            steps += Step(to, key, gated = true, copied = copied, unioned = true) { old -> selected.takeIf { selects(old) } }
        }
    }

    class ListedToggle(val id: String, val default: Boolean, val entry: String)

    internal class Step(
        val to: String, val key: String, val gated: Boolean, val copied: String? = null, val unioned: Boolean = false,
        val claims: Boolean = false, val declared: Boolean = true, val value: (OldRecord) -> JsonElement?,
    )

    internal class DefaultChange(val revision: Int, val feature: String, val key: String, val old: JsonElement)

    internal class OldRecord(
        record: JsonObject, enabledByDefault: Boolean, val merged: Boolean = false, val turnedOn: Boolean = false,
    ) {
        val settings: Map<String, JsonElement> = (record[SETTINGS] as? JsonObject).orEmpty() + (record - ENABLED - SETTINGS)
        val enabled: Boolean = (record[ENABLED] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: enabledByDefault

        fun on(id: String, default: Boolean): Boolean = enabled && switchedOn(id, default)

        fun switchedOn(id: String, default: Boolean): Boolean =
            (settings[id] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: default
    }

    companion object {
        private const val ENABLED = "enabled"
        private const val SETTINGS = "settings"
        private val ON = JsonPrimitive(true)
        val none = ConfigMoves(emptyList(), emptyList())

        fun build(configure: Builder.() -> Unit): ConfigMoves =
            Builder().apply(configure).apply { closeStage() }.let { ConfigMoves(it.stages.toList(), it.defaults.toList()) }
    }
}
