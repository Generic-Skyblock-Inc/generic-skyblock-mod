package dev.gsm.features.dungeons.routes

import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.Path

internal object SecretRouteCodec {
    const val VERSION = 1
    const val MAX_ROOMS = 500
    const val MAX_STEPS = 200
    const val MAX_POINTS = 500
    const val MAX_IMPORT_CHARS = 4 * 1024 * 1024

    @Serializable
    private data class RouteFile(val version: Int, val rooms: Map<String, SecretRoute>)

    private val compact = Json { ignoreUnknownKeys = true }
    private val pretty = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    fun encode(pack: SecretRoutePack, prettyPrint: Boolean = false): String =
        (if (prettyPrint) pretty else compact).encodeToString(RouteFile.serializer(), RouteFile(VERSION, pack.rooms))

    fun decode(text: String): SecretRoutePack {
        require(text.length <= MAX_IMPORT_CHARS) { "Route file is too large" }
        val file = compact.decodeFromString(RouteFile.serializer(), text.trim())
        require(file.version == VERSION) { "Unsupported route version ${file.version}" }
        validateRooms(file.rooms)
        return SecretRoutePack(file.rooms.filterValues { it.steps.isNotEmpty() })
    }

    fun encodeForStorage(pack: SecretRoutePack): String {
        validateRooms(pack.rooms)
        val text = encode(pack)
        require(text.length <= MAX_IMPORT_CHARS) { "Route file is too large" }
        return text
    }

    private fun validateRooms(rooms: Map<String, SecretRoute>) {
        require(rooms.size <= MAX_ROOMS) { "Route file has more than $MAX_ROOMS rooms" }
        for ((room, route) in rooms) validate(room, route)
    }

    private fun validate(room: String, route: SecretRoute) {
        require(room.isNotBlank()) { "Route room name is blank" }
        require(route.steps.size <= MAX_STEPS) { "Route for $room has more than $MAX_STEPS steps" }
        for (step in route.steps) {
            require(step.path.size <= MAX_POINTS) { "Route step in $room has more than $MAX_POINTS points" }
            require(step.at.finite && step.path.all(RoutePoint::finite)) { "Route for $room has an invalid point" }
        }
    }
}

internal class SecretRouteStore(resolvePath: () -> Path) {
    constructor(path: Path) : this({ path })

    private val path by lazy(resolvePath)

    var pack = SecretRoutePack()
        private set
    var readable = false
        private set

    fun invalidate() {
        pack = SecretRoutePack()
        readable = false
    }

    fun load(): Exception? {
        if (readable) return null
        val stored = try {
            JsonFiles.readRecoverable(path) { content, _ -> SecretRouteCodec.decode(content) }
        } catch (corrupt: CharacterCodingException) {
            readable = true
            return corrupt
        } catch (unreadable: IOException) {
            return unreadable
        } catch (corrupt: IllegalArgumentException) {
            readable = true
            return corrupt
        }
        if (stored != null) pack = stored
        readable = true
        return null
    }

    fun update(change: (SecretRoutePack) -> SecretRoutePack): Boolean {
        if (!readable) return false
        val changed = change(pack)
        val content = changed.takeIf { it.rooms.isNotEmpty() }?.let(SecretRouteCodec::encodeForStorage)
        JsonFiles.writeOrDelete(path, "gsm-secret-routes-", content)
        pack = changed
        return true
    }
}
