package dev.gsm.features.render

import dev.gsm.util.JsonFiles
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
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
    SKYBLOCKER("skyblocker"),
}

internal object WaypointFormats {
    const val MAX_INPUT_CHARS = 1_000_000
    private const val MAX_DECODED_BYTES = 4 * MAX_INPUT_CHARS
    private const val SKYTILS_MARKER = "<Skytils-Waypoint-Data>"
    private const val SKYTILS_PREFIX = "$SKYTILS_MARKER(V1):"
    private const val FIRMAMENT_PREFIX = "FIRM_WAYPOINTS/"
    private const val SKYBLOCKER_PREFIX = "[Skyblocker-Waypoint-Data-V1]"
    private const val SKYBLOCKER_ORDERED_PREFIX = "[Skyblocker::OrderedWaypoints::v1]"
    private const val SKYBLOCKER_ALPHA = 0.5
    private const val MAX_NAME_NESTING = 16

    data class Imported(val format: WaypointFormat, val groups: List<WaypointGroup>)

    fun decode(text: String, defaultIsland: String?): Imported {
        val raw = text.trim()
        require(raw.isNotEmpty()) { "clipboard is empty" }
        require(raw.length <= MAX_INPUT_CHARS) { "too much waypoint data" }
        if (raw.startsWith(SKYBLOCKER_PREFIX)) {
            val content = gunzip(base64(raw.removePrefix(SKYBLOCKER_PREFIX)))
            return Imported(WaypointFormat.SKYBLOCKER, skyblocker(parse(content)))
        }
        if (raw.startsWith(SKYBLOCKER_ORDERED_PREFIX)) {
            val content = gunzip(base64(raw.removePrefix(SKYBLOCKER_ORDERED_PREFIX)))
            return Imported(WaypointFormat.SKYBLOCKER, skyblockerOrdered(parse(content), here(defaultIsland)))
        }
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
        WaypointFormat.SKYBLOCKER -> SKYBLOCKER_PREFIX + Base64.getEncoder().encodeToString(gzip(skyblockerJson(groups).toString()))
    }

    private fun here(defaultIsland: String?): String =
        requireNotNull(defaultIsland) { "these waypoints have no island, join skyblock to import them" }

    private fun decodeJson(root: JsonElement, defaultIsland: String?): Imported = when {
        root is JsonArray && root.any { it is JsonObject && "island" in it && "waypoints" in it } ->
            Imported(WaypointFormat.SKYBLOCKER, skyblocker(root))
        root is JsonArray -> Imported(WaypointFormat.COLEWEIGHT, listOf(numberedRoute(pointGroup("coleweight", here(defaultIsland), root))))
        root is JsonObject && "categories" in root -> Imported(WaypointFormat.SKYTILS, skytils(root, defaultIsland))
        root is JsonObject && "waypoints" in root -> Imported(WaypointFormat.FIRMAMENT, listOf(firmament(root, defaultIsland)))
        else -> throw IllegalArgumentException("unknown waypoint format")
    }

    private fun skyblocker(root: JsonElement): List<WaypointGroup> {
        val stored = root as? JsonArray ?: throw IllegalArgumentException("unknown waypoint format")
        val groups = stored.filterIsInstance<JsonObject>().mapNotNull { group ->
            val island = group.text("island")?.let(IslandModes::normalize) ?: return@mapNotNull null
            skyblockerGroup(group, island, group.flag("ordered") == true)
        }
        require(groups.isNotEmpty()) { "no waypoints" }
        return groups
    }

    private fun skyblockerOrdered(root: JsonElement, island: String): List<WaypointGroup> {
        val stored = root as? JsonObject ?: throw IllegalArgumentException("unknown waypoint format")
        val groups = stored.values.filterIsInstance<JsonObject>().mapNotNull { skyblockerGroup(it, island, ordered = true) }
        require(groups.isNotEmpty()) { "no waypoints" }
        return groups
    }

    private fun skyblockerGroup(group: JsonObject, island: String, ordered: Boolean): WaypointGroup? {
        val stored = (group["waypoints"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        val points = stored.mapNotNull { entry ->
            skyblockerPoint(entry)?.copy(enabled = entry.flag("shouldRender") != false, color = skyblockerColor(entry))
        }.take(WaypointGroup.MAX_WAYPOINTS)
        if (points.isEmpty()) return null
        return styledGroup(group.text("name") ?: "imported", island, points, group.flag("enabled") != false).copy(ordered = ordered)
    }

    private fun skyblockerPoint(entry: JsonObject): SavedWaypoint? {
        val pos = entry["pos"] as? JsonArray ?: return null
        if (pos.size != 3) return null
        val x = pos[0].blockCoordinate() ?: return null
        val y = pos[1].blockCoordinate() ?: return null
        val z = pos[2].blockCoordinate() ?: return null
        if (!WaypointParser.Position(x, y, z).valid) return null
        return SavedWaypoint(x, y, z, WaypointParser.cleanLabel(plainText(entry["name"], MAX_NAME_NESTING)))
    }

    private fun skyblockerColor(entry: JsonObject): Int? {
        val components = entry["colorComponents"] as? JsonArray ?: return null
        if (components.size != 3) return null
        return opaqueColor(components.map { (it as? JsonPrimitive)?.doubleOrNull?.takeIf(Double::isFinite) ?: return null })
    }

    private fun plainText(component: JsonElement?, nestingLeft: Int): String = when {
        nestingLeft == 0 -> ""
        component is JsonPrimitive -> component.contentOrNull.orEmpty()
        component is JsonArray -> component.joinToString("") { plainText(it, nestingLeft - 1) }
        component is JsonObject ->
            (component["text"] as? JsonPrimitive)?.contentOrNull.orEmpty() + plainText(component["extra"], nestingLeft - 1)
        else -> ""
    }

    private fun skytils(root: JsonElement, defaultIsland: String?): List<WaypointGroup> {
        val categories = (root as? JsonObject)?.get("categories") as? JsonArray ?: throw IllegalArgumentException("no waypoint categories")
        return categories.mapNotNull { element ->
            val category = element as? JsonObject ?: return@mapNotNull null
            val island = category.text("island")?.let(IslandModes::normalize) ?: here(defaultIsland)
            val points = category["waypoints"] as? JsonArray ?: return@mapNotNull null
            pointGroup(category.text("name") ?: "skytils", island, points)
        }
    }

    private fun firmament(root: JsonElement, defaultIsland: String?): WaypointGroup {
        val group = root as? JsonObject ?: throw IllegalArgumentException("firmament waypoints must be an object")
        val points = group["waypoints"] as? JsonArray ?: throw IllegalArgumentException("no waypoints")
        return pointGroup(group.text("label") ?: "firmament", here(defaultIsland), points).copy(ordered = group.flag("isOrdered") == true)
    }

    private fun numberedRoute(group: WaypointGroup): WaypointGroup {
        if (group.waypoints.size < 2) return group
        val numbers = group.waypoints.map { it.name?.toIntOrNull() ?: return group }
        val sorted = group.waypoints.zip(numbers).sortedBy { it.second }.map { it.first.copy(name = null) }
        return group.copy(waypoints = sorted, ordered = true)
    }

    private fun pointGroup(name: String, island: String, elements: JsonArray): WaypointGroup {
        val points = elements.filterIsInstance<JsonObject>().mapNotNull { entry ->
            point(entry)?.copy(enabled = entry.flag("enabled") != false, color = color(entry))
        }.take(WaypointGroup.MAX_WAYPOINTS)
        require(points.isNotEmpty()) { "no waypoints" }
        return styledGroup(name, island, points, enabled = true)
    }

    private fun styledGroup(name: String, island: String, points: List<SavedWaypoint>, enabled: Boolean): WaypointGroup {
        val color = points.mapNotNull { it.color }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: WaypointGroup.DEFAULT_COLOR
        val anyShown = points.any { it.enabled }
        return WaypointGroup(
            name = WaypointGroup.cleanName(name) ?: "imported",
            island = island,
            enabled = enabled && anyShown,
            color = color,
            waypoints = points.map { it.copy(enabled = it.enabled || !anyShown, color = it.color?.takeIf { own -> own != color }) },
        )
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
        return opaqueColor(listOf("r", "g", "b").map {
            (entry[it] as? JsonPrimitive)?.doubleOrNull?.takeIf(Double::isFinite) ?: return null
        })
    }

    private fun opaqueColor(channels: List<Double>): Int {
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
                        put("enabled", group.enabled && point.enabled)
                        put("color", group.colorOf(point))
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
            val color = group.colorOf(point)
            put("x", point.x)
            put("y", point.y)
            put("z", point.z)
            put("r", (color shr 16 and 0xFF) / 255.0)
            put("g", (color shr 8 and 0xFF) / 255.0)
            put("b", (color and 0xFF) / 255.0)
            when {
                group.ordered -> putJsonObject("options") { put("name", index + 1) }
                point.name != null -> putJsonObject("options") { put("name", point.name) }
            }
        })
    }

    private fun skyblockerJson(groups: List<WaypointGroup>) = buildJsonArray {
        for (group in groups) add(buildJsonObject {
            put("name", group.name)
            put("island", group.island)
            putJsonArray("waypoints") {
                for (point in group.waypoints) add(buildJsonObject {
                    val color = group.colorOf(point)
                    putJsonArray("pos") {
                        add(point.x)
                        add(point.y)
                        add(point.z)
                    }
                    put("name", point.name ?: "")
                    putJsonArray("colorComponents") {
                        add((color shr 16 and 0xFF) / 255.0)
                        add((color shr 8 and 0xFF) / 255.0)
                        add((color and 0xFF) / 255.0)
                    }
                    put("alpha", SKYBLOCKER_ALPHA)
                    put("shouldRender", group.enabled && point.enabled)
                })
            }
            put("ordered", group.ordered)
        })
    }

    private fun parse(text: String): JsonElement = try {
        JsonFiles.compactJson.parseToJsonElement(text)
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
        throw IllegalArgumentException("broken waypoint data")
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)

    private fun JsonObject.flag(key: String): Boolean? = (this[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

    private fun JsonObject.coordinate(key: String): Int? = this[key].blockCoordinate()

    private fun JsonElement?.blockCoordinate(): Int? {
        val value = (this as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() } ?: return null
        if (value !in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()) return null
        return floor(value).toInt()
    }

    private const val OPAQUE = 0xFF000000.toInt()
}
