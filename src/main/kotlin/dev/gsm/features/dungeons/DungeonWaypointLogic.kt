package dev.gsm.features.dungeons

import dev.gsm.util.string
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.minecraft.world.phys.AABB
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Base64
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.floor
import kotlin.math.roundToInt

internal enum class DungeonWaypointType(val label: String) {
    NORMAL("Normal"),
    SECRET("Secret"),
    ETHERWARP("Etherwarp"),
    MOVE("Move"),
    LOOK("Look"),
    BLOCK("Block"),
    NONE("None"),
    AOTV("AOTV"),
    PEARL("Pearl"),
    SUPERBOOM("Superboom"),
    STONK("Stonk"),
    ENTRANCE("Entrance"),
    PRINCE("Prince"),
    ;

    val isTeleport: Boolean get() = this == ETHERWARP || this == AOTV

    fun next(): DungeonWaypointType = entries[(ordinal + 1) % entries.size]

    companion object {
        fun parse(name: String): DungeonWaypointType? = entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
    }
}

internal data class DungeonWaypoint(
    val pos: RoomPos,
    val argb: Int,
    val filled: Boolean,
    val depth: Boolean,
    val shape: AABB,
    val title: String?,
    val type: DungeonWaypointType,
)

internal data class DungeonWaypointPack(val rooms: Map<String, List<DungeonWaypoint>> = emptyMap()) {
    val size get() = rooms.values.sumOf { it.size }

    fun inRoom(room: String): List<DungeonWaypoint> = rooms[room].orEmpty()

    fun at(room: String, pos: RoomPos): DungeonWaypoint? = inRoom(room).firstOrNull { it.pos == pos }

    fun nearestWithin(
        room: String,
        target: RoomPos,
        maxDistance: Int,
        filter: (DungeonWaypoint) -> Boolean = { true },
    ): DungeonWaypoint? = inRoom(room)
        .filter { filter(it) && it.pos.distanceSquared(target) <= maxDistance * maxDistance }
        .minByOrNull { it.pos.distanceSquared(target) }

    fun with(room: String, waypoint: DungeonWaypoint): DungeonWaypointPack =
        replaceRoom(room, inRoom(room).filter { it.pos != waypoint.pos } + waypoint)

    fun without(room: String, pos: RoomPos): DungeonWaypointPack = replaceRoom(room, inRoom(room).filter { it.pos != pos })

    fun cleared(room: String): DungeonWaypointPack = replaceRoom(room, emptyList())

    fun merged(other: DungeonWaypointPack): DungeonWaypointPack {
        val result = rooms.toMutableMap()
        for ((room, waypoints) in other.rooms) {
            val byPos = LinkedHashMap<RoomPos, DungeonWaypoint>()
            inRoom(room).associateByTo(byPos) { it.pos }
            waypoints.associateByTo(byPos) { it.pos }
            if (byPos.isNotEmpty()) result[room] = byPos.values.toList()
        }
        return DungeonWaypointPack(result)
    }

    private fun replaceRoom(room: String, waypoints: List<DungeonWaypoint>): DungeonWaypointPack =
        DungeonWaypointPack(if (waypoints.isEmpty()) rooms - room else rooms + (room to waypoints))
}

internal data class DungeonWaypointLibrary(
    val active: String = DEFAULT_PACK,
    val packs: Map<String, DungeonWaypointPack> = mapOf(DEFAULT_PACK to DungeonWaypointPack()),
) {
    val activePack: DungeonWaypointPack get() = packs[active] ?: DungeonWaypointPack()

    fun isEmpty(): Boolean = packs.size <= 1 && active == DEFAULT_PACK && activePack.size == 0

    fun withActivePack(pack: DungeonWaypointPack): DungeonWaypointLibrary =
        copy(packs = packs + (active to pack))

    fun select(name: String): DungeonWaypointLibrary? {
        val clean = normalizePackName(name) ?: return null
        if (clean !in packs) return null
        return copy(active = clean)
    }

    fun create(name: String): DungeonWaypointLibrary? {
        val clean = normalizePackName(name) ?: return null
        if (clean in packs) return null
        return copy(active = clean, packs = packs + (clean to DungeonWaypointPack()))
    }

    fun delete(name: String): DungeonWaypointLibrary? {
        val clean = normalizePackName(name) ?: return null
        if (clean !in packs || packs.size <= 1) return null
        val nextPacks = packs - clean
        val nextActive = if (active == clean) nextPacks.keys.first() else active
        return DungeonWaypointLibrary(nextActive, nextPacks)
    }

    companion object {
        const val DEFAULT_PACK = "default"
        private val validPackName = Regex("""[A-Za-z0-9_-]{1,32}""")

        fun normalizePackName(name: String): String? = name.trim().takeIf(validPackName::matches)
    }
}

internal enum class DungeonRoomShape(val id: String, val tiles: Int) {
    ONE_BY_ONE("1x1", 1),
    ONE_BY_TWO("1x2", 2),
    ONE_BY_THREE("1x3", 3),
    ONE_BY_FOUR("1x4", 4),
    TWO_BY_TWO("2x2", 4),
    L("L", 3),
}

internal data class CatalogRoom(val name: String, val shape: DungeonRoomShape, val maxSecrets: Int = 0)

internal data class IdentifiedRoom(val name: String, val tiles: Set<RoomTile>, val frame: RoomFrame)

internal class DungeonRoomCatalog(rooms: List<Entry>) {
    @Serializable
    data class Entry(val name: String, val shape: String, val cores: List<Int>, val maxSecrets: Int = 0)

    private val byCore: Map<Int, CatalogRoom> = buildMap {
        for (entry in rooms) {
            val shape = DungeonRoomShape.entries.firstOrNull { it.id == entry.shape } ?: continue
            val room = CatalogRoom(entry.name, shape, entry.maxSecrets)
            for (core in entry.cores) put(core, room)
        }
    }

    operator fun get(core: Int): CatalogRoom? = byCore[core]

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String) = DungeonRoomCatalog(json.decodeFromString<List<Entry>>(text))

        val bundled: DungeonRoomCatalog by lazy {
            val stream = checkNotNull(DungeonRoomCatalog::class.java.getResourceAsStream("/assets/gsm/dungeons/rooms.json")) {
                "Missing dungeon room data"
            }
            parse(stream.use { it.readBytes().decodeToString() })
        }
    }
}

internal object DungeonWaypointLogic {
    private const val FAIRY = "Fairy"

    fun visibleWaypoints(
        waypoints: List<DungeonWaypoint>,
        shownLabels: Set<String>,
        editMode: Boolean,
        hideUsed: Boolean,
        isUsed: (DungeonWaypoint) -> Boolean,
    ): List<DungeonWaypoint> = waypoints.filter { waypoint ->
        if ((waypoint.argb ushr 24) == 0) return@filter false
        if (editMode) return@filter true
        waypoint.type.label in shownLabels && !(hideUsed && isUsed(waypoint))
    }

    fun identify(
        start: RoomTile,
        catalog: DungeonRoomCatalog,
        coreAt: (RoomTile) -> RoomCore,
        isClay: (RoomPos) -> Boolean,
    ): IdentifiedRoom? {
        if (!start.inGrid) return null
        val core = coreAt(start)
        val roofY = core.highestY ?: return null
        val room = catalog[core.hash] ?: return null
        val tiles = connectedTiles(start, room, catalog, coreAt) ?: return null
        val frame = when {
            room.shape != DungeonRoomShape.ONE_BY_ONE -> geometryFrame(room.shape, tiles)
            room.name == FAIRY -> corner(start, RoomRotation.SOUTH)
            else -> RoomIdentity.roomFrame(start.centerX, start.centerZ, roofY, isClay)
        } ?: return null
        return IdentifiedRoom(room.name, tiles, frame)
    }

    private fun connectedTiles(
        start: RoomTile,
        room: CatalogRoom,
        catalog: DungeonRoomCatalog,
        coreAt: (RoomTile) -> RoomCore,
    ): Set<RoomTile>? {
        val found = linkedSetOf(start)
        val queue = ArrayDeque(listOf(start))
        while (queue.isNotEmpty()) {
            for (next in queue.removeFirst().neighbours()) {
                if (!next.inGrid || next in found) continue
                val core = coreAt(next)
                if (core.highestY == null || catalog[core.hash]?.name != room.name) continue
                found += next
                if (found.size > room.shape.tiles) return null
                queue += next
            }
        }
        return found.takeIf { it.size == room.shape.tiles }
    }

    fun geometryFrame(shape: DungeonRoomShape, tiles: Set<RoomTile>): RoomFrame? {
        if (tiles.size != shape.tiles) return null
        val minX = tiles.minOf { it.x }
        val minZ = tiles.minOf { it.z }
        val topLeft = RoomTile(minX, minZ)
        if (shape != DungeonRoomShape.L) {
            val vertical = tiles.all { it.x == minX }
            return if (vertical) corner(topLeft, RoomRotation.WEST) else corner(topLeft, RoomRotation.SOUTH)
        }
        val block = listOf(topLeft, RoomTile(minX + 1, minZ), RoomTile(minX, minZ + 1), RoomTile(minX + 1, minZ + 1))
        val missing = block.singleOrNull { it !in tiles } ?: return null
        return when (missing) {
            block[1] -> corner(block[0], RoomRotation.SOUTH)
            block[3] -> corner(block[1], RoomRotation.WEST)
            block[2] -> corner(block[3], RoomRotation.NORTH)
            else -> corner(block[2], RoomRotation.EAST)
        }
    }

    private fun corner(tile: RoomTile, rotation: RoomRotation) =
        RoomFrame(tile.centerX + rotation.dx, tile.centerZ + rotation.dz, rotation)
}

internal class WaypointLimitExceeded(val limit: Int) : IllegalArgumentException("Waypoint pack has more than $limit waypoints")

internal object DungeonWaypointCodec {
    const val MAX_WAYPOINTS = 20_000
    private const val MAX_IMPORT_BYTES = 8 * 1024 * 1024
    private val compact = Json
    private val pretty = Json { prettyPrint = true }
    private val unitShape = AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
    private val legacyShapeKeys = listOf(
        listOf("minX", "minY", "minZ", "maxX", "maxY", "maxZ"),
        listOf("field_1323", "field_1322", "field_1321", "field_1320", "field_1325", "field_1324"),
        listOf("field_72340_a", "field_72338_b", "field_72339_c", "field_72336_d", "field_72337_e", "field_72334_f"),
    )
    private val hexColor = Regex("#?([0-9A-Fa-f]{6})([0-9A-Fa-f]{2})?")

    fun encodeJson(pack: DungeonWaypointPack, prettyPrint: Boolean = false): String {
        val tree = encodePackObject(pack)
        return (if (prettyPrint) pretty else compact).encodeToString(JsonElement.serializer(), tree)
    }

    fun encodeLibraryJson(library: DungeonWaypointLibrary, prettyPrint: Boolean = false): String {
        if (library.packs.size == 1 && library.active == DungeonWaypointLibrary.DEFAULT_PACK) {
            return encodeJson(library.activePack, prettyPrint)
        }
        val tree = buildJsonObject {
            put("active", library.active)
            put("packs", buildJsonObject {
                for ((name, pack) in library.packs) put(name, encodePackObject(pack))
            })
        }
        return (if (prettyPrint) pretty else compact).encodeToString(JsonElement.serializer(), tree)
    }

    fun decodeLibraryJson(text: String): DungeonWaypointLibrary {
        val tree = compact.parseToJsonElement(text) as? JsonObject ?: throw IllegalArgumentException("Waypoint pack must be a JSON object")
        val packsNode = tree["packs"] as? JsonObject
        if (packsNode != null) {
            val packs = linkedMapOf<String, DungeonWaypointPack>()
            for ((name, value) in packsNode) {
                val roomObj = value as? JsonObject ?: throw IllegalArgumentException("Pack $name must be a JSON object")
                packs[name] = decodeRooms(roomListsFromObject(roomObj))
            }
            if (packs.isEmpty()) return DungeonWaypointLibrary()
            val active = tree.string("active")?.takeIf { it in packs } ?: packs.keys.first()
            return DungeonWaypointLibrary(active, packs)
        }
        val pack = decodeRooms(roomListsFromObject(tree))
        return DungeonWaypointLibrary(DungeonWaypointLibrary.DEFAULT_PACK, mapOf(DungeonWaypointLibrary.DEFAULT_PACK to pack))
    }

    private fun encodePackObject(pack: DungeonWaypointPack) = buildJsonObject {
        for ((room, waypoints) in pack.rooms) put(room, buildJsonArray { waypoints.forEach { add(encodeWaypoint(it)) } })
    }

    fun decodeJson(text: String): DungeonWaypointPack = decodeRooms(roomLists(text))

    private fun roomLists(text: String): Map<String, JsonArray> {
        val tree = compact.parseToJsonElement(text) as? JsonObject ?: throw IllegalArgumentException("Waypoint pack must be a JSON object")
        val packsNode = tree["packs"] as? JsonObject
        if (packsNode != null) {
            val merged = linkedMapOf<String, MutableList<JsonElement>>()
            for ((name, packElement) in packsNode) {
                val packObj = packElement as? JsonObject ?: throw IllegalArgumentException("Pack $name must be a JSON object")
                for ((room, list) in roomListsFromObject(packObj)) {
                    merged.getOrPut(room) { mutableListOf() }.addAll(list)
                }
            }
            return merged.mapValues { (_, list) -> JsonArray(list) }
        }
        return roomListsFromObject(tree)
    }

    private fun roomListsFromObject(tree: JsonObject): Map<String, JsonArray> =
        tree.mapValues { (room, waypoints) ->
            waypoints as? JsonArray ?: throw IllegalArgumentException("Waypoints for $room must be a list")
        }

    private fun decodeRooms(lists: Map<String, JsonArray>): DungeonWaypointPack = DungeonWaypointPack(
        lists.mapValues { (_, list) -> list.map { decodeWaypoint(it) }.distinctBy { it.pos } }.filterValues { it.isNotEmpty() },
    )

    private fun decodeImport(text: String): DungeonWaypointPack {
        val lists = roomLists(text)
        if (lists.values.sumOf { it.size } > MAX_WAYPOINTS) throw WaypointLimitExceeded(MAX_WAYPOINTS)
        return decodeRooms(lists)
    }

    fun export(pack: DungeonWaypointPack): String {
        val bytes = ByteArrayOutputStream()
        GZIPOutputStream(bytes).use { it.write(encodeJson(pack).encodeToByteArray()) }
        return Base64.getEncoder().encodeToString(bytes.toByteArray())
    }

    fun import(text: String): DungeonWaypointPack {
        val input = text.trim()
        if (input.startsWith("{")) return decodeImport(input)
        val compressed = Base64.getMimeDecoder().decode(input)
        val json = try {
            GZIPInputStream(compressed.inputStream()).use { stream ->
                val bytes = stream.readNBytes(MAX_IMPORT_BYTES + 1)
                if (bytes.size > MAX_IMPORT_BYTES) throw IllegalArgumentException("Waypoint pack is too large")
                bytes.decodeToString()
            }
        } catch (error: IOException) {
            throw IllegalArgumentException("Waypoint pack is not valid compressed data", error)
        }
        return decodeImport(json)
    }

    fun colorHex(argb: Int): String = String.format(Locale.ROOT, "#%06X%02X", argb and 0xFFFFFF, argb ushr 24)

    private fun encodeWaypoint(waypoint: DungeonWaypoint) = buildJsonObject {
        put("blockPos", buildJsonObject {
            put("x", waypoint.pos.x)
            put("y", waypoint.pos.y)
            put("z", waypoint.pos.z)
        })
        put("color", colorHex(waypoint.argb))
        put("filled", waypoint.filled)
        put("depth", waypoint.depth)
        put("aabb", buildJsonObject {
            put("minX", waypoint.shape.minX)
            put("minY", waypoint.shape.minY)
            put("minZ", waypoint.shape.minZ)
            put("maxX", waypoint.shape.maxX)
            put("maxY", waypoint.shape.maxY)
            put("maxZ", waypoint.shape.maxZ)
        })
        waypoint.title?.let { put("title", it) }
        put("type", waypoint.type.name)
    }

    private fun decodeWaypoint(element: JsonElement): DungeonWaypoint {
        val node = element as? JsonObject ?: throw IllegalArgumentException("Waypoint must be a JSON object")
        val position = (node["blockPos"] as? JsonObject) ?: node
        val type = node.string("type")?.let(DungeonWaypointType::parse)
            ?: if (node["secret"].boolean() == true) DungeonWaypointType.SECRET else DungeonWaypointType.NORMAL
        return DungeonWaypoint(
            pos = RoomPos(position.coord("x"), position.coord("y"), position.coord("z")),
            argb = decodeColor(node["color"] ?: throw IllegalArgumentException("Waypoint is missing a color")),
            filled = node["filled"].boolean() ?: false,
            depth = node["depth"].boolean() ?: false,
            shape = (node["aabb"] as? JsonObject)?.let(::decodeShape) ?: unitShape,
            title = node.string("title")?.takeIf { it.isNotBlank() },
            type = type,
        )
    }

    private fun decodeShape(node: JsonObject): AABB {
        val keys = legacyShapeKeys.firstOrNull { it.first() in node } ?: return unitShape
        val values = keys.map { node.double(it) }
        return AABB(values[0], values[1], values[2], values[3], values[4], values[5])
    }

    private fun decodeColor(element: JsonElement): Int = when (element) {
        is JsonPrimitive -> {
            if (element.isString) parseColor(element.content)
            else element.intOrNull ?: element.content.toLongOrNull()?.toInt() ?: throw IllegalArgumentException("Invalid waypoint color $element")
        }
        is JsonObject -> {
            val rgbaRaw = (element["rgba"] as? JsonPrimitive)?.let { it.intOrNull ?: it.content.toLongOrNull()?.toInt() }
            val argbRaw = (element["argb"] as? JsonPrimitive)?.let { it.intOrNull ?: it.content.toLongOrNull()?.toInt() }
            when {
                rgbaRaw != null -> ((rgbaRaw ushr 8) and 0x00FFFFFF) or ((rgbaRaw and 0xFF) shl 24)
                argbRaw != null -> argbRaw
                else -> {
                    val r = colorChannel(element["r"] ?: element["red"])
                    val g = colorChannel(element["g"] ?: element["green"])
                    val b = colorChannel(element["b"] ?: element["blue"])
                    val a = colorChannel(element["a"] ?: element["alpha"], default = 255)
                    (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
        }
        else -> throw IllegalArgumentException("Invalid waypoint color $element")
    }

    private fun colorChannel(element: JsonElement?, default: Int? = null): Int {
        val prim = element as? JsonPrimitive ?: return default ?: throw IllegalArgumentException("Waypoint color missing channel")
        val value = prim.doubleOrNull?.takeIf { it.isFinite() } ?: throw IllegalArgumentException("Invalid color channel $element")
        return if (value in 0.0..1.0 && '.' in prim.content) (value * 255.0).roundToInt().coerceIn(0, 255)
        else value.roundToInt().coerceIn(0, 255)
    }

    private fun parseColor(text: String): Int {
        val match = hexColor.matchEntire(text.trim()) ?: throw IllegalArgumentException("Invalid waypoint color $text")
        val rgb = match.groupValues[1].toInt(16)
        val alpha = match.groupValues[2].ifEmpty { "FF" }.toInt(16)
        return alpha shl 24 or rgb
    }

    private fun JsonObject.coord(key: String): Int {
        val prim = this[key] as? JsonPrimitive ?: throw IllegalArgumentException("Waypoint is missing $key")
        prim.intOrNull?.let { return it }
        val dbl = prim.doubleOrNull?.takeIf { it.isFinite() } ?: throw IllegalArgumentException("Waypoint is missing $key")
        return floor(dbl).toInt()
    }

    private fun JsonObject.double(key: String): Double =
        (this[key] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() } ?: throw IllegalArgumentException("Waypoint box is missing $key")

    private fun JsonElement?.boolean(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull
}

internal object DungeonWaypointUrlLoader {
    const val MAX_URL_BYTES = 2 * 1024 * 1024
    private const val MAX_REDIRECTS = 3
    private val timeout = Duration.ofSeconds(10)
    private val client by lazy {
        HttpClient.newBuilder()
            .connectTimeout(timeout)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build()
    }

    fun validateUri(raw: String, resolver: (String) -> Array<InetAddress> = InetAddress::getAllByName): URI {
        val uri = try {
            URI(raw.trim())
        } catch (error: Exception) {
            throw IllegalArgumentException("invalid url", error)
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            throw IllegalArgumentException("only https urls are allowed")
        }
        val host = uri.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("url is missing a host")
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) {
            throw IllegalArgumentException("local hosts are not allowed")
        }
        val addresses = try {
            resolver(host)
        } catch (error: Exception) {
            throw IllegalArgumentException("could not resolve host $host", error)
        }
        if (addresses.isEmpty() || addresses.any(::isBlockedAddress)) {
            throw IllegalArgumentException("private or local addresses are not allowed")
        }
        return uri
    }

    fun isBlockedAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress
        ) return true
        val bytes = address.address
        if (address is Inet4Address && bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 100 && b1 in 64..127) return true
            if (b0 == 0) return true
        }
        if (address is Inet6Address && bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFF
            if ((b0 and 0xFE) == 0xFC) return true
        }
        return false
    }

    fun fetchText(rawUrl: String): String {
        var current = validateUri(rawUrl)
        repeat(MAX_REDIRECTS + 1) { hop ->
            val request = HttpRequest.newBuilder(current)
                .timeout(timeout)
                .header("User-Agent", "GenericSkyblockMod")
                .GET()
                .build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
            val status = response.statusCode()
            if (status in 300..399) {
                response.body().close()
                if (hop >= MAX_REDIRECTS) throw IOException("too many redirects")
                val location = response.headers().firstValue("location").orElseThrow { IOException("redirect missing location") }
                current = validateUri(current.resolve(location).toString())
                return@repeat
            }
            if (status !in 200..299) {
                response.body().close()
                throw IOException("http status $status")
            }
            response.body().use { stream ->
                val bytes = stream.readNBytes(MAX_URL_BYTES + 1)
                if (bytes.size > MAX_URL_BYTES) throw IllegalArgumentException("url response is larger than 2mb")
                return bytes.decodeToString()
            }
        }
        throw IOException("too many redirects")
    }
}
