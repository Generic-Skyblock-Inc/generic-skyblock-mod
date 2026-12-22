package dev.gsm.core.config

import dev.gsm.util.InputUtil
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.intOrNull

enum class SettingKind { TOGGLE, SLIDER, DROPDOWN, COLOR, KEYBIND, TEXT, MULTI_SELECT, HUD, ACTION }

sealed class SettingEntry(
    val id: String,
    val name: String,
    val group: String?,
    val kind: SettingKind,
    val visibleWhen: () -> Boolean = { true },
) {
    var description: String = ""
        internal set

    init {
        require(id.matches(Regex("[a-z][a-z0-9_-]*"))) { "Invalid setting id: $id" }
        require(name.isNotBlank())
    }
}

open class Setting<T> internal constructor(
    id: String,
    name: String,
    group: String?,
    kind: SettingKind,
    default: T,
    private val serializer: KSerializer<T>,
    private val normalize: (T) -> T = { it },
    visibleWhen: () -> Boolean = { true },
) : SettingEntry(id, name, group, kind, visibleWhen) {
    val defaultValue: T = normalize(default)
    internal var configRevision: ConfigRevision? = null
    internal var localOnly: Boolean = false
        private set

    @Volatile
    var value: T = defaultValue
        set(value) {
            val next = normalize(value)
            if (next == field) return
            field = next
            configRevision?.bump()
        }

    fun reset() {
        value = defaultValue
    }

    internal fun encode(json: Json): JsonElement = json.encodeToJsonElement(serializer, value)

    internal fun encodeDefault(json: Json): JsonElement = json.encodeToJsonElement(serializer, defaultValue)

    internal fun encodeOverride(json: Json): JsonElement? {
        val current = value
        if (current == defaultValue) return null
        return json.encodeToJsonElement(serializer, current).takeUnless { it == encodeDefault(json) }
    }

    internal fun storedLocally(): Setting<T> = apply { localOnly = true }

    internal fun canRestore(json: Json, element: JsonElement): Boolean {
        if (!accepts(element)) return false
        return try {
            normalize(json.decodeFromJsonElement(serializer, element))
            true
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    internal fun restore(json: Json, element: JsonElement?) {
        if (element == null || !accepts(element)) {
            reset()
            return
        }
        try {
            value = json.decodeFromJsonElement(serializer, element)
        } catch (_: IllegalArgumentException) {
            reset()
        }
    }

    private fun accepts(element: JsonElement): Boolean = when (kind) {
        SettingKind.TOGGLE, SettingKind.SLIDER, SettingKind.COLOR ->
            element is JsonPrimitive && element !is JsonNull && !element.isString
        SettingKind.DROPDOWN, SettingKind.TEXT -> element is JsonPrimitive && element.isString
        SettingKind.KEYBIND -> element is JsonPrimitive && (element.isString || element.intOrNull != null)
        SettingKind.MULTI_SELECT -> element is JsonArray && element.all { it is JsonPrimitive && it.isString }
        SettingKind.HUD -> element is JsonObject
        SettingKind.ACTION -> false
    }
}

class KeybindSetting internal constructor(
    id: String, name: String, group: String?, default: String, visibleWhen: () -> Boolean = { true },
) : Setting<String>(id, name, group, SettingKind.KEYBIND, default, KeybindSerializer, ::normalizeKeybind, visibleWhen)

internal fun normalizeKeybind(name: String): String {
    if (!name.startsWith("key.keyboard.") && !name.startsWith("key.mouse.") && !name.startsWith("scancode.")) return ""
    return InputUtil.canonicalName(name)
}

private object KeybindSerializer : JsonTransformingSerializer<String>(String.serializer()) {
    override fun transformDeserialize(element: JsonElement): JsonElement =
        if (element is JsonPrimitive && !element.isString && element.intOrNull != null) JsonPrimitive("") else element
}

class SliderSetting internal constructor(
    id: String, name: String, group: String?, default: Double, val range: ClosedFloatingPointRange<Double>,
    serializer: KSerializer<Double>, visibleWhen: () -> Boolean = { true },
    val step: Double = 0.0, val format: ((Double) -> String)? = null,
) : Setting<Double>(id, name, group, SettingKind.SLIDER, default, serializer, {
    require(it.isFinite())
    val stepped = if (step > 0) range.start + Math.round((it - range.start) / step) * step else it
    (Math.round(stepped * 1e9) / 1e9).coerceIn(range)
}, visibleWhen) {
    val stepper get() = step > 0

    init {
        require(range.start.isFinite() && range.endInclusive.isFinite() && !range.isEmpty())
        require(step >= 0 && step.isFinite())
    }
}

class ColorSetting internal constructor(
    id: String, name: String, group: String?, default: Int, serializer: KSerializer<Int>, val alpha: Boolean,
    visibleWhen: () -> Boolean = { true },
) : Setting<Int>(id, name, group, SettingKind.COLOR, default, serializer, visibleWhen = visibleWhen)

class ChoiceSetting<T> internal constructor(
    id: String, name: String, group: String?, kind: SettingKind, default: T,
    serializer: KSerializer<T>, options: List<String>, visibleWhen: () -> Boolean = { true }, normalize: (T) -> T,
) : Setting<T>(id, name, group, kind, default, serializer, normalize, visibleWhen) {
    val options: List<String> = java.util.Collections.unmodifiableList(options.toList())
}

@Serializable
enum class HudAnchor { TOP_LEFT, TOP_CENTER, TOP_RIGHT, CENTER_LEFT, CENTER, CENTER_RIGHT, BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT }

@Serializable
data class HudBounds(
    val x: Float = 0f,
    val y: Float = 0f,
    val scale: Float = 1f,
    val width: Float = 0f,
    val height: Float = 0f,
    val anchor: HudAnchor = HudAnchor.TOP_LEFT,
) {
    init {
        require(x.isFinite() && y.isFinite() && scale.isFinite() && scale > 0f)
        require(width.isFinite() && height.isFinite() && width >= 0f && height >= 0f)
    }

    companion object {
        const val MIN_SCALE = .5f
        const val MAX_SCALE = 3f
    }
}

class HudElementSetting internal constructor(
    id: String, name: String, group: String?, default: HudBounds, previewLines: List<String>,
    visibleWhen: () -> Boolean = { true },
    internal val onToggle: ((Boolean) -> Unit)? = null,
) : Setting<HudBounds>(id, name, group, SettingKind.HUD, default, HudBounds.serializer(), {
    it.copy(scale = it.scale.coerceIn(HudBounds.MIN_SCALE, HudBounds.MAX_SCALE))
}, visibleWhen) {
    val previewLines = previewLines.toList()
    var bounds: HudBounds
        get() = value
        set(bounds) { value = bounds }
}

class ActionSetting internal constructor(
    id: String, name: String, group: String?, private val callback: () -> Unit, visibleWhen: () -> Boolean = { true },
) : SettingEntry(id, name, group, SettingKind.ACTION, visibleWhen) {
    fun run() = callback()
}
