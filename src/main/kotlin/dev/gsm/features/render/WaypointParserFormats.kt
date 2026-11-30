package dev.gsm.features.render

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.floor
import kotlin.math.roundToInt

internal enum class WaypointFormat(val id: String) {
    SKYTILS("skytils"),
    FIRMAMENT("firmament"),
    COLEWEIGHT("coleweight"),
}

internal object WaypointFormats {
    const val MAX_INPUT_CHARS = 1_000_000
    private const val MAX_DECODED_BYTES = 4 * MAX_INPUT_CHARS
    private const val SKYTILS_MARKER = "<Skytils-Waypoint-Data>"
    private const val SKYTILS_PREFIX = "$SKYTILS_MARKER(V1):"
    private const val FIRMAMENT_PREFIX = "FIRM_WAYPOINTS/"
    private val json = Json { ignoreUnknownKeys = true }

    data class Imported(val format: WaypointFormat, val groups: List<WaypointGroup>)

    fun decode(text: String, defaultIsland: String): Imported {
        val raw = text.trim()
        require(raw.isNotEmpty()) { "clipboard is empty" }
        require(raw.length <= MAX_INPUT_CHARS) { "too much waypoint data" }
        if (raw.startsWith(SKYTILS_MARKER)) {
            require(raw.startsWith(SKYTILS_PREFIX)) { "unknown skytils waypoint version" }
            val content = gunzip(base64(raw.removePrefix(SKYTILS_PREFIX)))
            return Imported(WaypointFormat.SKYTILS, skytils(parse(content), defaultIsland))
        }
        if (raw.startsWith("[") || raw.startsWith("{")) return decodeJson(parse(raw), defaultIsland)
        val decoded = base64(raw).decodeToString().trim()
        if (decoded.startsWith(FIRMAMENT_PREFIX)) {
            return Imported(WaypointFormat.FIRMAMENT, listOf(firmament(parse(decoded.removePrefix(FIRMAMENT_PREFIX)), defaultIsland)))
        }
        return decodeJson(parse(decoded), defaultIsland)
    }

    fun encode(format: WaypointFormat, groups: List<WaypointGroup>): String = when (format) {
        WaypointFormat.SKYTILS -> SKYTILS_PREFIX + Base64.getEncoder().encodeToString(gzip(skytilsJson(groups).toString()))
        WaypointFormat.FIRMAMENT -> Base64.getEncoder().encodeToString((FIRMAMENT_PREFIX + firmamentJson(groups)).encodeToByteArray())
        WaypointFormat.COLEWEIGHT -> coleweightJson(groups).toString()
    }

    private fun decodeJson(root: JsonElement, defaultIsland: String): Imported = when {
        root is JsonArray -> Imported(WaypointFormat.COLEWEIGHT, listOf(numberedRoute(pointGroup("coleweight", defaultIsland, root))))
        root is JsonObject && "categories" in root -> Imported(WaypointFormat.SKYTILS, skytils(root, defaultIsland))
        root is JsonObject && "waypoints" in root -> Imported(WaypointFormat.FIRMAMENT, listOf(firmament(root, defaultIsland)))
        else -> throw IllegalArgumentException("unknown waypoint format")
    }

    private fun skytils(root: JsonElement, defaultIsland: String): List<WaypointGroup> {
        val categories = (root as? JsonObject)?.get("categories") as? JsonArray ?: throw IllegalArgumentException("no waypoint categories")
        return categories.mapNotNull { element ->
            val category = element as? JsonObject ?: return@mapNotNull null
            val island = category.text("island")?.let(IslandModes::normalize) ?: defaultIsland
            val points = category["waypoints"] as? JsonArray ?: return@mapNotNull null
            pointGroup(category.text("name") ?: "skytils", island, points)
        }
    }

    private fun firmament(root: JsonElement, defaultIsland: String): WaypointGroup {
        val group = root as? JsonObject ?: throw IllegalArgumentException("firmament waypoints must be an object")
        val points = group["waypoints"] as? JsonArray ?: throw IllegalArgumentException("no waypoints")
        return pointGroup(group.text("label") ?: "firmament", defaultIsland, points).copy(ordered = group.flag("isOrdered") == true)
    }

    private fun numberedRoute(group: WaypointGroup): WaypointGroup {
        if (group.waypoints.size < 2) return group
        val numbers = group.waypoints.map { it.name?.toIntOrNull() ?: return group }
        val sorted = group.waypoints.zip(numbers).sortedBy { it.second }.map { it.first.copy(name = null) }
        return group.copy(waypoints = sorted, ordered = true)
    }

    private fun pointGroup(name: String, island: String, elements: JsonArray): WaypointGroup {
        val objects = elements.filterIsInstance<JsonObject>()
        val points = objects.mapNotNull(::point).take(WaypointGroup.MAX_WAYPOINTS)
        require(points.isNotEmpty()) { "no waypoints" }
        val color = objects.firstNotNullOfOrNull(::color) ?: WaypointGroup.DEFAULT_COLOR
        val enabled = objects.any { it.flag("enabled") != false }
        return WaypointGroup(WaypointGroup.cleanName(name) ?: "imported", island, enabled, color, points)
    }

    private fun point(entry: JsonObject): SavedWaypoint? {
        val x = entry.coordinate("x") ?: return null
        val y = entry.coordinate("y") ?: return null
        val z = entry.coordinate("z") ?: return null
        if (!WaypointParser.Position(x, y, z).valid) return null
        val name = entry.text("name") ?: (entry["options"] as? JsonObject)?.text("name")
        return SavedWaypoint(x, y, z, name?.let(WaypointParser::cleanLabel))
    }

    private fun color(entry: JsonObject): Int? {
        (entry["color"] as? JsonPrimitive)?.intOrNull?.let { return it or OPAQUE }
        val channels = listOf("r", "g", "b").map {
            (entry[it] as? JsonPrimitive)?.doubleOrNull?.takeIf(Double::isFinite) ?: return null
        }
        val scale = if (channels.all { it <= 1.0 }) 255.0 else 1.0
        val (r, g, b) = channels.map { (it * scale).roundToInt().coerceIn(0, 255) }
        return OPAQUE or (r shl 16) or (g shl 8) or b
    }

    private fun skytilsJson(groups: List<WaypointGroup>) = buildJsonObject {
        putJsonArray("categories") {
            for (group in groups) add(buildJsonObject {
                put("name", group.name)
                put("island", group.island)
                putJsonArray("waypoints") {
                    for (point in group.waypoints) add(buildJsonObject {
                        put("name", point.name ?: "")
                        put("x", point.x)
                        put("y", point.y)
                        put("z", point.z)
                        put("enabled", group.enabled)
                        put("color", group.color)
                        put("addedAt", 0)
                    })
                }
            })
        }
    }

    private fun firmamentJson(groups: List<WaypointGroup>) = buildJsonObject {
        val label = groups.firstOrNull()?.name ?: "gsm"
        put("label", label)
        put("id", label.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "gsm" })
        put("isRelativeTo", null as String?)
        putJsonArray("waypoints") {
            for (point in groups.flatMap { it.waypoints }) add(buildJsonObject {
                put("x", point.x)
                put("y", point.y)
                put("z", point.z)
            })
        }
        put("isOrdered", groups.singleOrNull()?.ordered == true)
    }

    private fun coleweightJson(groups: List<WaypointGroup>) = buildJsonArray {
        for (group in groups) for ((index, point) in group.waypoints.withIndex()) add(buildJsonObject {
            put("x", point.x)
            put("y", point.y)
            put("z", point.z)
            put("r", (group.color shr 16 and 0xFF) / 255.0)
            put("g", (group.color shr 8 and 0xFF) / 255.0)
            put("b", (group.color and 0xFF) / 255.0)
            when {
                group.ordered -> putJsonObject("options") { put("name", index + 1) }
                point.name != null -> putJsonObject("options") { put("name", point.name) }
            }
        })
    }

    private fun parse(text: String): JsonElement = try {
        json.parseToJsonElement(text)
    } catch (_: SerializationException) {
        throw IllegalArgumentException("unknown waypoint format")
    }

    private fun base64(text: String): ByteArray = try {
        Base64.getDecoder().decode(text.filterNot(Char::isWhitespace))
    } catch (_: IllegalArgumentException) {
        throw IllegalArgumentException("unknown waypoint format")
    }

    private fun gzip(text: String): ByteArray = ByteArrayOutputStream().also { output ->
        GZIPOutputStream(output).use { it.write(text.encodeToByteArray()) }
    }.toByteArray()

    private fun gunzip(bytes: ByteArray): String = try {
        GZIPInputStream(ByteArrayInputStream(bytes)).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                require(output.size() + read <= MAX_DECODED_BYTES) { "too much waypoint data" }
                output.write(buffer, 0, read)
            }
            output.toString(Charsets.UTF_8)
        }
    } catch (_: IOException) {
        throw IllegalArgumentException("broken skytils waypoint data")
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)

    private fun JsonObject.flag(key: String): Boolean? = (this[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

    private fun JsonObject.coordinate(key: String): Int? {
        val value = (this[key] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() } ?: return null
        if (value !in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) return null
        return floor(value).toInt()
    }

    private const val OPAQUE = 0xFF000000.toInt()
}
