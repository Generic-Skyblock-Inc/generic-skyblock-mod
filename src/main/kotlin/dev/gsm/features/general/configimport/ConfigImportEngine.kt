package dev.gsm.features.general.configimport

import dev.gsm.core.config.ChoiceSetting
import dev.gsm.core.config.ColorSetting
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.Setting
import dev.gsm.core.config.SettingKind
import dev.gsm.core.config.SliderSetting
import dev.gsm.core.feature.FeatureRegistry
import dev.gsm.features.settings.PortableSetup
import dev.gsm.util.JsonFiles.prettyJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.math.BigInteger
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToLong

internal enum class SourceId(val id: String, val label: String) {
    SKYHANNI("skyhanni", "SkyHanni"),
    SKYBLOCKER("skyblocker", "Skyblocker"),
    ODIN("odin", "Odin"),
    NOAMM("noamm", "NoammAddons"),
    NOFRILLS("nofrills", "NoFrills"),
    FIRMAMENT("firmament", "Firmament"),
    SKYOCEAN("skyocean", "SkyOcean"),
    FEESH("feesh", "Feesh"),
    SBA("sba", "SkyblockAddons"),
    SBO("sbo", "SBO"),
    BLACKADDONS("blackaddons", "BlackAddons"),
}

internal data class ImportScreenSize(val width: Double, val height: Double)

internal val DEFAULT_IMPORT_SCREEN = ImportScreenSize(960.0, 540.0)
internal const val DEFAULT_IMPORT_GUI_SCALE = 2.0

internal interface ConversionContext {
    val screen: ImportScreenSize
    val guiScale: Double
    val registry: FeatureRegistry

    fun text(target: String): String = gsmSetting(registry, target)?.value as? String ?: ""
}

internal object SKIP

internal class Refusal(val reason: String)

internal interface SourceValues {
    operator fun get(key: String): Any?
    fun containsKey(key: String): Boolean
    val entries: Set<Map.Entry<String, Any?>>
    val keys: Set<String>
}

internal class TrackedSourceValues(private val backing: Map<String, Any?>) : SourceValues {
    val seen = HashSet<String>()

    override fun get(key: String): Any? {
        seen.add(key)
        return backing[key]
    }

    override fun containsKey(key: String): Boolean {
        seen.add(key)
        return backing.containsKey(key)
    }

    override val entries: Set<Map.Entry<String, Any?>> get() = backing.entries
    override val keys: Set<String> get() = backing.keys
}

internal data class SourceFile(val path: String, val json: Any?)
internal data class Reading(val values: Map<String, Any?>, val version: String? = null, val inUse: Boolean = true)

internal typealias Convert = (Any?, SourceValues, ConversionContext) -> Any?

internal enum class RuleMerge { REPLACE, COMBINE }

internal data class Rule(
    val from: String,
    val to: String,
    val convert: Convert? = null,
    val whenPaths: List<String> = emptyList(),
    val merge: RuleMerge = RuleMerge.REPLACE,
    val carriesOff: Boolean = false,
)

internal interface ConfigSource {
    val id: SourceId
    val label: String get() = id.label
    fun read(file: SourceFile, registry: FeatureRegistry): Reading?
    val rules: List<Rule>
    fun portable(values: SourceValues, context: ConversionContext): PortableData = PortableData()
    fun leftOut(values: SourceValues, context: ConversionContext): List<Pair<String, String>> = emptyList()
    fun ignoresUnmapped(path: String): Boolean = false
    fun staysOnInOldMod(path: String): Boolean = false
    fun filesNotInUse(files: List<UploadedFile>): Set<String> = emptySet()
    fun ownerSwitches(path: String): List<String> = ownerSwitchPaths(path)
}

internal fun ownerSwitchPaths(path: String): List<String> = buildList {
    for ((index, separator) in path.withIndex()) {
        if (separator != '/' && separator != '.') continue
        val group = path.substring(0, index)
        add(group)
        if (separator == '.') add("$group.enabled")
    }
}.filter { it != path }

internal data class UploadedFile(val path: String, val text: String)

internal data class FileStatus(
    val path: String,
    val source: ConfigSource? = null,
    val version: String? = null,
    val refused: String? = null,
)

internal data class SourceInput(val source: ConfigSource, val values: LinkedHashMap<String, Any?>)

internal data class ReadFilesResult(val statuses: List<FileStatus>, val inputs: List<SourceInput>)

internal data class AppliedRule(val mod: SourceId, val from: String, val to: String, val value: JsonElement)
internal data class RuleProblem(val mod: SourceId, val from: String, val to: String, val reason: String)
internal data class UnmappedPath(val mod: SourceId, val path: String)

internal enum class ImportScope { EVERYTHING, ENABLED_ONLY }

internal data class ConvertOptions(
    val screen: ImportScreenSize = DEFAULT_IMPORT_SCREEN,
    val guiScale: Double = DEFAULT_IMPORT_GUI_SCALE,
    val scope: ImportScope = ImportScope.EVERYTHING,
)

internal data class ConversionResult(
    val config: JsonObject,
    val setups: Map<PortableSetup, JsonElement>,
    val builtSetups: BuiltSetups,
    val applied: List<AppliedRule>,
    val problems: List<RuleProblem>,
    val unmapped: List<UnmappedPath>,
)

internal data class HudValue(
    val x: Double,
    val y: Double,
    val scale: Double = 1.0,
    val anchor: HudAnchor = HudAnchor.TOP_LEFT,
)

internal data class HudBox(val left: Double, val top: Double, val width: Double, val height: Double)

internal const val HUD_SCALE_MIN = 0.5
internal const val HUD_SCALE_MAX = 3.0

internal fun jsRound(value: Double): Double {
    val rounded = floor(value + 0.5)
    return if (rounded == 0.0) 0.0 else rounded
}

internal fun round2(value: Double): Double {
    val rounded = jsRound(value * 100.0) / 100.0
    return if (rounded == 0.0) 0.0 else rounded
}

internal fun finiteNumber(value: Any?): Double? = when (value) {
    is Number -> value.toDouble().takeIf { it.isFinite() }
    else -> null
}

internal fun isFiniteNumber(value: Any?): Boolean = finiteNumber(value) != null

internal fun wholeNumber(value: Any?): Double? {
    val number = finiteNumber(value) ?: return null
    return number.takeIf { floor(it) == it }
}

internal fun exactInt(value: Any?): Int? {
    val number = wholeNumber(value) ?: return null
    if (number < Int.MIN_VALUE.toDouble() || number > Int.MAX_VALUE.toDouble()) return null
    return number.toInt()
}

internal fun int32(value: Any?): Int? = wholeNumber(value)?.toLong()?.toInt()

internal fun versionText(raw: Any?): String? = when (raw) {
    is String -> raw
    is Boolean -> raw.toString()
    is Number -> raw.toDouble().let { if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString() }
    else -> null
}

private val JS_DECIMAL_PATTERN = Regex("^[+-]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][+-]?\\d+)?$")
private val JS_HEX_PATTERN = Regex("^0[xX]([0-9a-fA-F]+)$")
private val JS_OCTAL_PATTERN = Regex("^0[oO]([0-7]+)$")
private val JS_BINARY_PATTERN = Regex("^0[bB]([01]+)$")

internal fun parseJsNumber(text: String, emptyAsZero: Boolean = false): Double? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return if (emptyAsZero) 0.0 else null
    if (trimmed == "Infinity" || trimmed == "+Infinity") return Double.POSITIVE_INFINITY
    if (trimmed == "-Infinity") return Double.NEGATIVE_INFINITY
    JS_HEX_PATTERN.matchEntire(trimmed)?.let { return BigInteger(it.groupValues[1], 16).toDouble() }
    JS_OCTAL_PATTERN.matchEntire(trimmed)?.let { return BigInteger(it.groupValues[1], 8).toDouble() }
    JS_BINARY_PATTERN.matchEntire(trimmed)?.let { return BigInteger(it.groupValues[1], 2).toDouble() }
    if (!JS_DECIMAL_PATTERN.matches(trimmed)) return null
    return trimmed.toDoubleOrNull()
}

internal fun asMap(value: Any?): Map<String, Any?>? {
    @Suppress("UNCHECKED_CAST")
    return value as? Map<String, Any?>
}

internal fun asList(value: Any?): List<Any?>? = value as? List<*>

internal fun isObject(value: Any?): Boolean = value is Map<*, *>

internal fun gsmSetting(registry: FeatureRegistry, target: String): Setting<*>? {
    val dot = target.indexOf('.')
    if (dot < 0) return null
    val feature = registry[target.substring(0, dot)] ?: return null
    val settingId = target.substring(dot + 1)
    return feature.settings.filterIsInstance<Setting<*>>().firstOrNull { it.id == settingId }
}

internal fun parseLenient(text: String): Any? = try {
    parseJson(if (text.isNotEmpty() && text[0] == '\uFEFF') text.substring(1) else text)
} catch (_: StackOverflowError) {
    throw IllegalArgumentException("json is nested too deep")
}

private fun parseJson(clean: String): Any? {
    val element = try {
        prettyJson.parseToJsonElement(clean)
    } catch (_: Exception) {
        prettyJson.parseToJsonElement(stripJsonComments(clean))
    }
    return jsonElementToAny(element)
}

internal fun jsonElementToAny(element: JsonElement): Any? = when (element) {
    JsonNull -> null
    is JsonPrimitive -> when {
        element.isString -> element.content
        element.booleanOrNull != null -> element.booleanOrNull
        element.doubleOrNull != null -> element.doubleOrNull
        else -> throw IllegalArgumentException("invalid json literal: ${element.content}")
    }
    is JsonArray -> element.map(::jsonElementToAny)
    is JsonObject -> LinkedHashMap<String, Any?>(element.size).apply {
        for ((key, value) in element) put(key, jsonElementToAny(value))
    }
}

private fun stripJsonComments(text: String): String {
    val noComments = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val c = text[i]
        val n = if (i + 1 < text.length) text[i + 1] else '\u0000'
        when {
            c == '"' -> {
                val start = i++
                while (i < text.length && text[i] != '"') i += if (text[i] == '\\') 2 else 1
                if (i < text.length) i++
                noComments.append(text, start, i)
            }
            c == '/' && n == '/' -> {
                while (i < text.length && text[i] != '\n') i++
            }
            c == '/' && n == '*' -> {
                val end = text.indexOf("*/", i + 2)
                i = if (end < 0) text.length else end + 2
            }
            else -> {
                noComments.append(c)
                i++
            }
        }
    }
    val stripped = noComments.toString()
    val out = StringBuilder(stripped.length)
    var k = 0
    while (k < stripped.length) {
        val c = stripped[k]
        if (c == '"') {
            val start = k++
            while (k < stripped.length && stripped[k] != '"') k += if (stripped[k] == '\\') 2 else 1
            if (k < stripped.length) k++
            out.append(stripped, start, k)
        } else if (c == ',') {
            var j = k + 1
            while (j < stripped.length && stripped[j].isWhitespace()) j++
            if (j >= stripped.length || (stripped[j] != '}' && stripped[j] != ']')) out.append(c)
            k++
        } else {
            out.append(c)
            k++
        }
    }
    return out.toString()
}

internal fun fileName(path: String): String =
    path.replace('\\', '/').substringAfterLast('/').lowercase(Locale.ROOT)

internal fun pathEndsWith(path: String, tail: String): Boolean {
    val clean = "/" + path.replace('\\', '/').lowercase(Locale.ROOT)
    return clean.endsWith("/" + tail.lowercase(Locale.ROOT))
}

internal fun flattenObject(
    root: Map<String, Any?>,
    whole: (Map<String, Any?>) -> Boolean = { false },
    prefix: String = "",
): LinkedHashMap<String, Any?> {
    val out = LinkedHashMap<String, Any?>()
    fun walk(value: Any?, path: String) {
        val obj = asMap(value)
        if (obj != null && !(path != prefix && whole(obj))) {
            for ((k, v) in obj) walk(v, if (path.isEmpty()) k else "$path.$k")
        } else {
            out[path] = value
        }
    }
    walk(root, prefix)
    return out
}

private fun looksLikeGsmConfig(json: Any?, registry: FeatureRegistry): Boolean {
    val obj = asMap(json) ?: return false
    if (obj["format"] == "gsm-config") return true
    if (isFiniteNumber(obj["v"]) && isObject(obj["config"])) return true
    return obj.keys.any { registry[it] != null && isObject(obj[it]) }
}

internal fun readFiles(
    sources: List<ConfigSource>,
    files: List<UploadedFile>,
    registry: FeatureRegistry,
): ReadFilesResult {
    val statuses = mutableListOf<FileStatus>()
    val merged = LinkedHashMap<SourceId, SourceInput>()
    for (file in files) {
        val json = try {
            parseLenient(file.text)
        } catch (_: Exception) {
            statuses += FileStatus(file.path, refused = "that file is not json")
            continue
        }
        var hitSource: ConfigSource? = null
        var hitReading: Reading? = null
        var readFailure: String? = null
        for (source in sources) {
            val reading = try {
                source.read(SourceFile(file.path, json), registry)
            } catch (error: Exception) {
                val detail = error.message?.trim()?.takeIf { it.isNotEmpty() } ?: "unexpected error"
                if (readFailure == null) readFailure = "failed to read ${source.label.lowercase(Locale.ROOT)} config: $detail"
                null
            }
            if (reading != null) {
                hitSource = source
                hitReading = reading
                break
            }
        }
        if (hitSource == null || hitReading == null) {
            val reason = readFailure ?: if (looksLikeGsmConfig(json, registry)) {
                "that is already a gsm config"
            } else {
                "couldnt tell which mod this file is from"
            }
            statuses += FileStatus(file.path, refused = reason)
            continue
        }
        statuses += FileStatus(file.path, hitSource, hitReading.version?.takeIf(String::isNotEmpty))
        val existing = merged[hitSource.id]
        if (existing != null) {
            for ((k, v) in hitReading.values) existing.values[k] = v
        } else {
            merged[hitSource.id] = SourceInput(hitSource, LinkedHashMap(hitReading.values))
        }
    }
    return ReadFilesResult(statuses, merged.values.toList())
}

internal val SETUP_FEATURES: List<Pair<PortableSetup, String>> = listOf(
    PortableSetup.SHORTCUTS to "command_aliases",
    PortableSetup.HOTKEYS to "command_hotkeys",
    PortableSetup.INVENTORY_BUTTONS to "inventory_buttons",
    PortableSetup.WAYPOINT_GROUPS to "waypoints",
)

internal fun convert(
    inputs: List<SourceInput>,
    registry: FeatureRegistry,
    options: ConvertOptions = ConvertOptions(),
): ConversionResult {
    val settings = LinkedHashMap<String, LinkedHashMap<String, JsonElement>>()
    val enabled = LinkedHashMap<String, Boolean>()
    val applied = mutableListOf<AppliedRule>()
    val problems = mutableListOf<RuleProblem>()
    val unmapped = mutableListOf<UnmappedPath>()
    var portable = PortableData()
    val enabledOnly = options.scope == ImportScope.ENABLED_ONLY
    val combinedTargets = LinkedHashSet<String>()
    val sharedTargets = inputs.flatMap { it.source.rules }.filter { it.merge == RuleMerge.COMBINE }.mapTo(HashSet()) { it.to }
    val offInNewFeatures = mutableListOf<AppliedRule>()
    var modSettings = LinkedHashMap<String, LinkedHashMap<String, JsonElement>>()
    val context = object : ConversionContext {
        override val screen: ImportScreenSize get() = options.screen
        override val guiScale: Double get() = options.guiScale
        override val registry: FeatureRegistry get() = registry

        override fun text(target: String): String {
            val (featureId, settingId) = target.split('.', limit = 2)
            val converted = modSettings[featureId]?.get(settingId) ?: settings[featureId]?.get(settingId)
            return (converted as? JsonPrimitive)?.content ?: super.text(target)
        }
    }

    for ((source, plain) in inputs) {
        val mod = source.id
        val values = TrackedSourceValues(plain)
        val modEnabled = HashSet<String>()
        val switchedOffFeatures = HashSet<String>()
        val modApplied = mutableListOf<AppliedRule>()
        val modOff = mutableListOf<AppliedRule>()
        modSettings = LinkedHashMap()
        val underSwitchedOff = { path: String -> enabledOnly && source.ownerSwitches(path).any { plain[it] == false } }
        for (rule in source.rules) {
            if (!values.containsKey(rule.from)) continue
            if (underSwitchedOff(rule.from)) continue
            if (rule.whenPaths.any { !truthy(values[it]) }) continue
            val raw = values[rule.from]
            val value = if (rule.convert != null) rule.convert.invoke(raw, values, context) else raw
            if (value === SKIP || value == null) continue
            if (value is Refusal) {
                problems += RuleProblem(mod, rule.from, rule.to, value.reason)
                continue
            }

            val (featureId, settingId, entry) = ruleTarget(rule.to)
            val feature = registry[featureId]
            if (feature == null) {
                problems += RuleProblem(mod, rule.from, rule.to, "gsm has no such feature")
                continue
            }
            if (settingId == null) {
                if (value !is Boolean) {
                    problems += RuleProblem(mod, rule.from, rule.to, "feature switch needs true or false")
                    continue
                }
                if (!feature.toggleable) continue
                if (enabledOnly && !value) {
                    switchedOffFeatures += featureId
                    continue
                }
                enabled[featureId] = (enabled[featureId] ?: false) || value
                modEnabled += featureId
                modApplied += AppliedRule(mod, rule.from, rule.to, JsonPrimitive(value))
                continue
            }
            val setting = feature.settings.filterIsInstance<Setting<*>>().firstOrNull { it.id == settingId }
            if (setting == null) {
                problems += RuleProblem(mod, rule.from, rule.to, "gsm has no such setting")
                continue
            }
            if (setting.localOnly) continue
            when (val checked = if (entry == null) checkSetting(setting, value) else checkEntry(setting, entry, value)) {
                is CheckResult.Error -> {
                    problems += RuleProblem(mod, rule.from, rule.to, checked.reason)
                    continue
                }
                is CheckResult.Ok -> {
                    val combines = rule.merge == RuleMerge.COMBINE
                    val off = checked.element == JsonPrimitive(false)
                    if (enabledOnly && if (combines) raw == false else off && !rule.carriesOff) {
                        if (off) modOff += AppliedRule(mod, rule.from, rule.to, checked.element)
                        continue
                    }
                    for (warning in checked.warnings) {
                        problems += RuleProblem(mod, rule.from, rule.to, warning)
                    }
                    val record = modSettings.getOrPut(featureId) { LinkedHashMap() }
                    val key = if (entry == null) settingId else "$settingId[$entry]"
                    record[key] = if (rule.to in sharedTargets) combined(record[key], checked.element) else checked.element
                    if (combines) combinedTargets += rule.to
                    modApplied += AppliedRule(mod, rule.from, rule.to, checked.element)
                }
            }
        }
        for (featureId in switchedOffFeatures - modEnabled) {
            modSettings.remove(featureId)
            modApplied.removeAll { it.to.substringBefore('.') == featureId }
        }
        for ((featureId, modRecord) in modSettings) {
            val record = settings.getOrPut(featureId) { LinkedHashMap() }
            for ((key, value) in modRecord) {
                record[key] = if ("$featureId.$key" in sharedTargets) combined(record[key], value) else value
            }
        }
        applied += modApplied
        offInNewFeatures += modOff.filter { it.to.substringBefore('.') in modEnabled && registry[it.to.substringBefore('.')]?.enabled == false }
        portable = mergePortable(portable, source.portable(values, context))
        for ((from, reason) in source.leftOut(values, context)) problems += RuleProblem(mod, from, "", reason)
        for ((path, value) in plain) {
            if (value == true && path !in values.seen && !source.ignoresUnmapped(path) && !underSwitchedOff(path)) {
                unmapped += UnmappedPath(mod, path)
            }
        }
    }
    if (enabledOnly) {
        for (target in combinedTargets) {
            val featureId = target.substringBefore('.')
            val settingId = target.substringAfter('.')
            val record = settings[featureId] ?: continue
            if (enabled[featureId] == true || record[settingId] != JsonPrimitive(false)) continue
            val list = settingId.substringBefore('[')
            if (record.any { (key, value) -> value == JsonPrimitive(true) && key.substringBefore('[') == list }) continue
            record.remove(settingId)
            if (record.isEmpty()) settings.remove(featureId)
            applied.removeAll { it.to == target }
        }
    }
    for (off in offInNewFeatures) {
        val record = settings.getOrPut(off.to.substringBefore('.')) { LinkedHashMap() }
        if (record.putIfAbsent(off.to.substringAfter('.'), off.value) == null) applied += off
    }

    for ((featureId, record) in settings) foldEntries(registry, featureId, record)
    val built = buildSetups(portable)
    for ((section, feature) in SETUP_FEATURES) {
        if (section in built.sections && feature !in enabled) enabled[feature] = true
    }

    val ids = (settings.keys + enabled.keys).sorted()
    val configMap = LinkedHashMap<String, JsonElement>(ids.size)
    for (id in ids) {
        val record = LinkedHashMap<String, JsonElement>()
        enabled[id]?.let { record["enabled"] = JsonPrimitive(it) }
        val featureSettings = settings[id].orEmpty()
        for (key in featureSettings.keys.sorted()) {
            record[key] = featureSettings.getValue(key)
        }
        configMap[id] = JsonObject(record)
    }
    return ConversionResult(
        config = JsonObject(configMap),
        setups = built.sections,
        builtSetups = built,
        applied = applied,
        problems = problems,
        unmapped = unmapped,
    )
}

internal data class RuleTarget(val feature: String, val setting: String?, val entry: String?)

private val ENTRY_TARGET = Regex("^([^.\\[\\]]+)\\.([^.\\[\\]]+)\\[([^\\[\\]]+)]$")

internal fun ruleTarget(to: String): RuleTarget {
    ENTRY_TARGET.matchEntire(to)?.let { return RuleTarget(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
    val dot = to.indexOf('.')
    return if (dot < 0) RuleTarget(to, null, null) else RuleTarget(to.substring(0, dot), to.substring(dot + 1), null)
}

private fun checkEntry(setting: Setting<*>, entry: String, value: Any?): CheckResult {
    val options = (setting as? ChoiceSetting<*>)?.options.orEmpty()
    if (setting.kind != SettingKind.MULTI_SELECT || entry !in options) return CheckResult.Error("gsm has no entry \"$entry\"")
    return if (value is Boolean) CheckResult.Ok(JsonPrimitive(value)) else CheckResult.Error("needs true or false")
}

private fun foldEntries(registry: FeatureRegistry, featureId: String, record: LinkedHashMap<String, JsonElement>) {
    val picks = LinkedHashMap<String, LinkedHashMap<String, Boolean>>()
    val iterator = record.entries.iterator()
    while (iterator.hasNext()) {
        val (key, value) = iterator.next()
        val entry = ruleTarget("$featureId.$key").entry ?: continue
        picks.getOrPut(key.substringBefore('[')) { LinkedHashMap() }[entry] = value == JsonPrimitive(true)
        iterator.remove()
    }
    for ((settingId, chosen) in picks) {
        val setting = gsmSetting(registry, "$featureId.$settingId") as ChoiceSetting<*>
        val listed = (record[settingId] ?: setting.encodeDefault(prettyJson)) as? JsonArray
        val base = listed.orEmpty().map { (it as JsonPrimitive).content }
        record[settingId] = JsonArray(setting.options.filter { chosen[it] ?: (it in base) }.map(::JsonPrimitive))
    }
}

private fun combined(earlier: JsonElement?, value: JsonElement): JsonElement = when {
    earlier is JsonArray && value is JsonArray -> JsonArray((earlier + value).distinct())
    earlier == JsonPrimitive(true) && value == JsonPrimitive(false) -> earlier
    else -> value
}

private fun truthy(value: Any?): Boolean = when (value) {
    true -> true
    is Number -> value.toDouble() != 0.0 && value.toDouble().isFinite()
    is String -> value.isNotEmpty() && value != "false"
    else -> false
}

private sealed interface CheckResult {
    data class Ok(val element: JsonElement, val warnings: List<String> = emptyList()) : CheckResult
    data class Error(val reason: String) : CheckResult
}

private val KEY_NAME_PATTERN = Regex("^(key\\.keyboard\\.|key\\.mouse\\.)[a-z0-9._]+$")

private fun numberPrimitive(value: Double): JsonPrimitive {
    val clean = if (value == 0.0) 0.0 else value
    val asLong = clean.toLong()
    return if (asLong.toDouble() == clean && clean in -9007199254740991.0..9007199254740991.0) {
        JsonPrimitive(asLong)
    } else {
        JsonPrimitive(clean)
    }
}

private fun checkSetting(setting: Setting<*>, value: Any?): CheckResult {
    val result = when (setting.kind) {
        SettingKind.TOGGLE -> if (value is Boolean) CheckResult.Ok(JsonPrimitive(value)) else CheckResult.Error("needs true or false")
        SettingKind.SLIDER -> {
            val raw = finiteNumber(value) ?: return CheckResult.Error("needs a number")
            val slider = setting as? SliderSetting ?: return CheckResult.Error("needs a number")
            var v = raw.coerceIn(slider.range.start, slider.range.endInclusive)
            if (slider.step > 0.0) {
                v = minOf(slider.range.endInclusive, slider.range.start + jsRound((v - slider.range.start) / slider.step) * slider.step)
            }
            val rounded = jsRound(v * 1e9) / 1e9
            CheckResult.Ok(numberPrimitive(rounded))
        }
        SettingKind.DROPDOWN -> {
            val text = value as? String ?: return CheckResult.Error("needs a choice")
            val options = (setting as? ChoiceSetting<*>)?.options.orEmpty()
            val hit = options.firstOrNull { it.equals(text, ignoreCase = true) }
            if (hit != null) CheckResult.Ok(JsonPrimitive(hit)) else CheckResult.Error("gsm has no choice \"$text\"")
        }
        SettingKind.MULTI_SELECT -> {
            val list = asList(value) ?: return CheckResult.Error("needs a list")
            if (!list.all { it is String }) return CheckResult.Error("needs a list")
            val options = (setting as? ChoiceSetting<*>)?.options.orEmpty()
            val picked = LinkedHashSet<String>()
            val unknown = LinkedHashSet<String>()
            for (item in list) {
                val str = item as String
                val hit = options.firstOrNull { it.equals(str, ignoreCase = true) }
                if (hit != null) picked.add(hit) else unknown.add(str)
            }
            CheckResult.Ok(
                JsonArray(picked.map(::JsonPrimitive)),
                unknown.map { "gsm has no choice \"$it\"" },
            )
        }
        SettingKind.COLOR -> {
            val intValue = int32(value) ?: return CheckResult.Error("needs a color")
            val colorSetting = setting as? ColorSetting
            val normalized = if (colorSetting?.alpha == true) intValue else intValue and 0xFFFFFF
            CheckResult.Ok(JsonPrimitive(normalized))
        }
        SettingKind.KEYBIND -> {
            val text = value as? String ?: return CheckResult.Error("needs a key")
            if (text.isEmpty() || text == "key.keyboard.unknown") {
                CheckResult.Ok(JsonPrimitive(""))
            } else if (KEY_NAME_PATTERN.matches(text)) {
                CheckResult.Ok(JsonPrimitive(currentKeyName(text)))
            } else {
                CheckResult.Error("\"$text\" is not a key gsm knows")
            }
        }
        SettingKind.TEXT -> if (value is String) CheckResult.Ok(JsonPrimitive(value)) else CheckResult.Error("needs text")
        SettingKind.HUD -> checkHud(value)
        SettingKind.ACTION -> CheckResult.Error("not a setting")
    }
    if (result is CheckResult.Ok && !setting.canRestore(prettyJson, result.element)) {
        return CheckResult.Error("gsm rejected this value")
    }
    return result
}

private fun checkHud(value: Any?): CheckResult {
    val hud = value as? HudValue ?: return CheckResult.Error("needs a position")
    if (!hud.x.isFinite() || !hud.y.isFinite()) return CheckResult.Error("needs a position")
    if (!hud.scale.isFinite() || hud.scale <= 0.0) return CheckResult.Error("needs a scale")
    val rx = round2(hud.x)
    val ry = round2(hud.y)
    val rs = round2(hud.scale.coerceIn(HUD_SCALE_MIN, HUD_SCALE_MAX))
    val out = LinkedHashMap<String, JsonElement>()
    if (rx != 0.0) out["x"] = numberPrimitive(rx)
    if (ry != 0.0) out["y"] = numberPrimitive(ry)
    if (rs != 1.0) out["scale"] = numberPrimitive(rs)
    if (hud.anchor != HudAnchor.TOP_LEFT) out["anchor"] = JsonPrimitive(hud.anchor.name)
    return CheckResult.Ok(JsonObject(out))
}

private fun anchorZone(center: Double, extent: Double): Int = when {
    center < extent * 0.47 -> 0
    center > extent * 0.53 -> 2
    else -> 1
}

private val ANCHOR_GRID = arrayOf(
    arrayOf(HudAnchor.TOP_LEFT, HudAnchor.TOP_CENTER, HudAnchor.TOP_RIGHT),
    arrayOf(HudAnchor.CENTER_LEFT, HudAnchor.CENTER, HudAnchor.CENTER_RIGHT),
    arrayOf(HudAnchor.BOTTOM_LEFT, HudAnchor.BOTTOM_CENTER, HudAnchor.BOTTOM_RIGHT),
)

internal object HudHelper {
    fun at(x: Double, y: Double, scale: Double = 1.0, anchor: HudAnchor = HudAnchor.TOP_LEFT): HudValue =
        HudValue(x, y, if (scale.isFinite() && scale > 0.0) scale else 1.0, anchor)

    fun fromFraction(fx: Double, fy: Double, scale: Double, screen: ImportScreenSize): HudValue =
        at(fx * screen.width, fy * screen.height, scale)

    fun fromBox(box: HudBox, scale: Double, screen: ImportScreenSize): HudValue {
        val column = anchorZone(box.left + box.width / 2.0, screen.width)
        val row = anchorZone(box.top + box.height / 2.0, screen.height)
        return at(
            box.left - (screen.width - box.width) * (column / 2.0),
            box.top - (screen.height - box.height) * (row / 2.0),
            scale,
            ANCHOR_GRID[row][column],
        )
    }

    fun unlessAt(x: Double, y: Double, scale: Double, read: Convert): Convert = { v, src, context ->
        val obj = asMap(v)
        val ox = obj?.let { finiteNumber(it["x"]) }
        val oy = obj?.let { finiteNumber(it["y"]) }
        val os = obj?.let { finiteNumber(it["scale"]) } ?: 1.0
        if (obj != null && ox == x && oy == y && os == scale) SKIP else read(v, src, context)
    }
}

private fun clamp255(n: Double): Int = jsRound(n).roundToLong().coerceIn(0L, 255L).toInt()

internal fun argb(a: Double, r: Double, g: Double, b: Double): Int =
    (clamp255(a) shl 24) or (clamp255(r) shl 16) or (clamp255(g) shl 8) or clamp255(b)

internal fun argb(a: Int, r: Int, g: Int, b: Int): Int =
    (a.coerceIn(0, 255) shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

internal fun pick(
    table: List<Pair<String, String>>,
    on: (Any?) -> Boolean = { it == true },
): Convert = { _, src, _ ->
    table.filter { (p, _) -> src.containsKey(p) && on(src[p]) }.map { it.second }
}

internal fun defaultWith(target: String, entries: List<String>, read: Convert = Converters.bool): Convert = { v, src, context ->
    val defaults = gsmSetting(context.registry, target)?.encodeDefault(prettyJson) as? JsonArray
    if (defaults != null && read(v, src, context) == true) defaults.map { (it as JsonPrimitive).content } + entries else SKIP
}

internal class SectionSwitches(val feature: String, vararg val switches: String) {
    fun rules(
        from: String, on: Collection<String>, read: Convert = Converters.bool, others: Convert = Converters.whenOn(read, false),
    ): List<Rule> = buildList {
        add(Rule(from, feature, Converters.whenOn(read, true)))
        for (switch in switches) {
            val convert = if (switch in on) read else others
            add(Rule(from, "$feature.$switch", convert, merge = RuleMerge.COMBINE))
        }
    }
}

internal val PEST_SECTIONS = SectionSwitches(
    "pests", "show[Pests HUD]", "alerts[Pest Spawn]", "alerts[High Pest Count]", "alerts[Crop Fever]", "alerts[Coin Rain Overlay]",
    "show[Highlight Pests]", "show[Stereo Harmony Helper]", "show[Infested Plot Borders]", "show[Infested Plot Waypoints]",
    "show[Vacuum Trail Waypoint]",
)
internal val SACK_SECTIONS = SectionSwitches("sacks", "display", "chat_items")
internal val PLOT_SECTIONS = SectionSwitches("plots", "parts[Plot Map]", "parts[Plot Border]")
internal val STATUS_BAR_SECTIONS = SectionSwitches(
    "status_bars", "bars[Health]", "bars[Mana]", "bars[Defense]", "bars[Experience]", "bars[Speed]", "bars[Air]", "bars[Stats Text]",
    "hide[Hearts]", "hide[Hunger]", "hide[Armor]", "hide[Air]", "hide[Experience]", "hide[Action Bar Stats]",
)
internal val SYSTEM_INFO_SECTIONS = SectionSwitches(
    "system_info_hud", "show_fps", "show_ping", "show_tps", "show_server_tps", "show_cps", "show_coords", "show_facing", "show_clock",
)
internal val FISHING_TRACKER_SECTIONS = SectionSwitches(
    "fishing_tracker", "parts[Catches Since]", "parts[Sea Creatures]", "parts[Efficiency]", "parts[Personal Bests]",
)
internal val FISHING_EXTRA_SECTIONS = SectionSwitches(
    "fishing_extras", "extras[Lava Bobber Fix]", "extras[Bobbin' Time]", "extras[Frozen Blaze]", "extras[Ink and Rain]", "extras[Lotus Atoll]",
    "extras[Shuriken Mobs]", "extras[Fished Item Names]", "extras[Sulphur Skitter]", "extras[Thunder Sparks]",
)
internal val CHAT_TOOL_SECTIONS = SectionSwitches("chat_tools", "copy_right_click", "copy_ctrl_click", "image_preview")

internal enum class HexOrder { RGBA, ARGB }

private val HEX_COLOR_PATTERN = Regex("^#?([0-9a-f]{6}|[0-9a-f]{8})$", RegexOption.IGNORE_CASE)

internal object Converters {
    val not: Convert = { v, _, _ -> if (v is Boolean) !v else SKIP }
    val bool: Convert = { v, _, _ -> if (v is Boolean) v else SKIP }
    val num: Convert = { v, _, _ ->
        when (v) {
            is Number -> v.toDouble()
            is String -> parseJsNumber(v) ?: SKIP
            else -> SKIP
        }
    }
    fun scale(k: Double): Convert = { v, _, _ -> finiteNumber(v)?.let { it * k } ?: SKIP }
    val text: Convert = { v, _, _ -> if (v is String) v else SKIP }

    fun map(table: Map<String, Any?>): Convert = { v, _, _ ->
        val key = v.toString()
        val hit = table.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
        if (hit == null) SKIP else hit.value
    }

    fun index(options: List<Any?>): Convert = { v, _, _ ->
        val idx = exactInt(v)
        if (idx != null && idx in options.indices) options[idx] else SKIP
    }

    fun ifTrue(yes: Any?, no: Any? = SKIP): Convert = { v, _, _ ->
        when (v) {
            true -> yes
            false -> no
            else -> SKIP
        }
    }

    fun whenOn(read: Convert, value: Any?): Convert = { v, src, context ->
        if (read(v, src, context) == true) value else SKIP
    }

    fun hexColor(order: HexOrder): Convert = { v, _, _ ->
        val str = v as? String
        val match = str?.let { HEX_COLOR_PATTERN.matchEntire(it) }
        if (match == null) {
            SKIP
        } else {
            val hex = match.groupValues[1]
            val digits = when {
                hex.length == 6 -> "ff$hex"
                order == HexOrder.RGBA -> hex.substring(6) + hex.substring(0, 6)
                else -> hex
            }
            digits.toLong(16).toInt()
        }
    }

    val intColor: Convert = { v, _, _ ->
        val direct = int32(v)
        val objVal = asMap(v)?.get("value")?.let(::finiteNumber)?.toLong()?.toInt()
        when {
            direct != null -> direct
            objVal != null -> objVal
            v is String -> {
                val match = HEX_COLOR_PATTERN.matchEntire(v)
                if (match != null) {
                    val hex = match.groupValues[1]
                    if (hex.length == 6) (0xFF000000L or hex.toLong(16)).toInt() else hex.toLong(16).toInt()
                } else {
                    SKIP
                }
            }
            else -> SKIP
        }
    }

    val opaqueColor: Convert = { v, _, _ ->
        int32(v)?.let { it or 0xFF000000.toInt() } ?: SKIP
    }

    val key: Convert = { v, _, _ ->
        when {
            v is String -> v.lowercase(Locale.ROOT)
            else -> exactInt(v)?.let(::keyName) ?: SKIP
        }
    }
}

private val GLFW_NAMES = mapOf(
    32 to "space", 39 to "apostrophe", 44 to "comma", 45 to "minus", 46 to "period", 47 to "slash", 59 to "semicolon", 61 to "equal",
    91 to "left.bracket", 92 to "backslash", 93 to "right.bracket", 96 to "grave.accent", 161 to "world.1", 162 to "world.2",
    256 to "escape", 257 to "enter", 258 to "tab", 259 to "backspace", 260 to "insert", 261 to "delete", 262 to "right", 263 to "left",
    264 to "down", 265 to "up", 266 to "page.up", 267 to "page.down", 268 to "home", 269 to "end", 280 to "caps.lock", 281 to "scroll.lock",
    282 to "num.lock", 283 to "print.screen", 284 to "pause", 330 to "keypad.decimal", 331 to "keypad.divide", 332 to "keypad.multiply",
    333 to "keypad.subtract", 334 to "keypad.add", 335 to "keypad.enter", 336 to "keypad.equal", 340 to "left.shift", 341 to "left.control",
    342 to "left.alt", 343 to "left.win", 344 to "right.shift", 345 to "right.control", 346 to "right.alt", 347 to "right.win", 348 to "menu",
)

private val MOUSE_NAMES = listOf("left", "right", "middle")

private val CURRENT_KEY_NAMES =
    //? if >=26.3 {
    /*mapOf("key.keyboard.keypad.decimal" to "key.keyboard.keypad.period", "key.keyboard.menu" to "key.keyboard.application")
    *///?} else {
    mapOf("key.keyboard.keypad.period" to "key.keyboard.keypad.decimal", "key.keyboard.application" to "key.keyboard.menu")
    //?}

internal fun currentKeyName(name: String): String = CURRENT_KEY_NAMES[name] ?: name

internal fun keyName(glfwKey: Int): String? {
    if (glfwKey <= 0) return if (glfwKey == 0 || glfwKey == -1) "key.keyboard.unknown" else null
    if (glfwKey in 48..57) return "key.keyboard.${glfwKey - 48}"
    if (glfwKey in 65..90) return "key.keyboard.${(glfwKey + 32).toChar()}"
    if (glfwKey in 290..314) return "key.keyboard.f${glfwKey - 289}"
    if (glfwKey in 320..329) return "key.keyboard.keypad.${glfwKey - 320}"
    return GLFW_NAMES[glfwKey]?.let { "key.keyboard.$it" }
}

internal fun mouseName(button: Int): String? {
    if (button !in 0..7) return null
    return "key.mouse.${MOUSE_NAMES.getOrNull(button) ?: (button + 1)}"
}
