package dev.gsm.features.settings

import dev.gsm.core.config.Setting
import dev.gsm.core.feature.Feature
import dev.gsm.util.JsonFiles.prettyJson
import kotlinx.serialization.json.JsonObject

internal object FeatureSettingsCodec {
    private const val HEADER = "gsm settings"

    fun portable(feature: Feature): List<Setting<*>> = feature.settings.filterIsInstance<Setting<*>>().filterNot { it.localOnly }

    fun encode(feature: Feature): String {
        val values = JsonObject(portable(feature).associate { it.id to it.encode(prettyJson) })
        return "$HEADER ${feature.id}\n$values".also(::requireSize)
    }

    fun decode(feature: Feature, text: String): JsonObject {
        requireSize(text)
        val input = text.trim()
        require(input.startsWith("$HEADER ")) { "clipboard has no copied feature settings" }
        val copied = input.removePrefix(HEADER).trimStart()
        val id = copied.takeWhile { !it.isWhitespace() && it != '{' }
        require(id == feature.id) { "clipboard has settings of another feature" }
        val values = ConfigShareCodec.configObject(copied.removePrefix(id))
        val known = portable(feature).filter { it.id in values }
        require(known.isNotEmpty()) { "clipboard has no settings ${feature.name} knows" }
        return JsonObject(known.associate { setting ->
            val value = values.getValue(setting.id)
            require(setting.canRestore(prettyJson, value)) { "clipboard has a bad value for ${setting.name}" }
            setting.id to value
        })
    }

    private fun requireSize(text: String) =
        require(text.length <= MAX_JSON_BYTES && text.encodeToByteArray().size <= MAX_JSON_BYTES) { "settings are too big" }
}
