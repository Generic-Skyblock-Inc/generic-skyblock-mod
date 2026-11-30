package dev.gsm.core.net

import dev.gsm.util.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

object SkyBlockProfiles {
    fun all(root: JsonObject): List<JsonObject> = (root["profiles"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

    fun isSelected(profile: JsonObject): Boolean = (profile["selected"] as? JsonPrimitive)?.booleanOrNull == true

    fun selected(root: JsonObject): JsonObject? = all(root).firstOrNull(::isSelected)

    fun named(root: JsonObject, cuteName: String): JsonObject? =
        all(root).firstOrNull { it.string("cute_name").equals(cuteName, ignoreCase = true) }

    fun memberKey(uuid: String): String = uuid.replace("-", "").lowercase()
}
