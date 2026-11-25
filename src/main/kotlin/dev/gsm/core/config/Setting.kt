package dev.gsm.core.config

import dev.gsm.util.InputUtil
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.intOrNull

enum class SettingKind { TOGGLE, SLIDER, DROPDOWN, COLOR, KEYBIND, TEXT, MULTI_SELECT, HUD, ACTION }

sealed class SettingEntry(val id: String, val name: String, val group: String?, val kind: SettingKind) {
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
) : SettingEntry(id, name, group, kind) {
    val defaultValue: T = normalize(default)
    var value: T = defaultValue
        set(value) {
            field = normalize(value)
        }

    fun reset() {
        value = defaultValue
    }

    internal fun encode(json: Json): JsonElement = json.encodeToJsonElement(serializer, value)

    internal fun restore(json: Json, element: JsonElement?) {
        value = if (element == null) defaultValue else try {
            normalize(json.decodeFromJsonElement(serializer, element))
        } catch (_: IllegalArgumentException) {
            defaultValue
        }
    }
}

class KeybindSetting internal constructor(id: String, name: String, group: String?, default: String) :
    Setting<String>(id, name, group, SettingKind.KEYBIND, default, KeybindSerializer, InputUtil::canonicalName)

private object KeybindSerializer : JsonTransformingSerializer<String>(String.serializer()) {
    override fun transformDeserialize(element: JsonElement): JsonElement =
        if (element is JsonPrimitive && !element.isString && element.intOrNull != null) JsonPrimitive("") else element
}

class SliderSetting internal constructor(
    id: String, name: String, group: String?, default: Double, val range: ClosedFloatingPointRange<Double>,
    serializer: KSerializer<Double>,
) : Setting<Double>(id, name, group, SettingKind.SLIDER, default, serializer, {
    require(it.isFinite())
    it.coerceIn(range)
}) {
    init {
        require(range.start.isFinite() && range.endInclusive.isFinite() && !range.isEmpty())
    }
}

class ChoiceSetting<T> internal constructor(
    id: String, name: String, group: String?, kind: SettingKind, default: T,
    serializer: KSerializer<T>, val options: List<String>, normalize: (T) -> T,
) : Setting<T>(id, name, group, kind, default, serializer, normalize)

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
}

class HudElementSetting internal constructor(
    id: String, name: String, group: String?, default: HudBounds, previewLines: List<String>,
) : Setting<HudBounds>(id, name, group, SettingKind.HUD, default, HudBounds.serializer()) {
    val previewLines = previewLines.toList()
    var bounds: HudBounds
        get() = value
        set(bounds) { value = bounds }
}

class ActionSetting internal constructor(
    id: String, name: String, group: String?, private val callback: () -> Unit,
) : SettingEntry(id, name, group, SettingKind.ACTION) {
    fun run() = callback()
}
