package dev.gsm.features.dungeons.routes

import dev.gsm.features.dungeons.RoomFrame
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import net.minecraft.world.phys.Vec3
import kotlin.math.roundToLong

@Serializable
internal data class RoutePoint(val x: Double, val y: Double, val z: Double) {
    val finite get() = x.isFinite() && y.isFinite() && z.isFinite()

    fun distanceSquared(other: RoutePoint): Double {
        val dx = x - other.x
        val dy = y - other.y
        val dz = z - other.z
        return dx * dx + dy * dy + dz * dz
    }

    fun toVec3() = Vec3(x, y, z)

    fun rounded() = RoutePoint(round(x), round(y), round(z))

    companion object {
        private const val PRECISION = 100.0

        fun of(vec: Vec3) = RoutePoint(vec.x, vec.y, vec.z)

        fun blockCenter(x: Int, y: Int, z: Int) = RoutePoint(x + 0.5, y + 0.5, z + 0.5)

        private fun round(value: Double) = (value * PRECISION).roundToLong() / PRECISION
    }
}

@Serializable
internal enum class RouteStepType(val label: String, val secret: Boolean, val matchRangeSq: Double) {
    @SerialName("chest") CHEST("chest", true, 2.0),
    @SerialName("lever") LEVER("lever", true, 2.0),
    @SerialName("skull") SKULL("skull", true, 2.0),
    @SerialName("bat") BAT("bat", true, 25.0),
    @SerialName("item") ITEM("item", true, 9.0),
    @SerialName("etherwarp") ETHERWARP("etherwarp", false, 2.25),
    @SerialName("aotv") AOTV("aotv", false, 4.0),
}

@Serializable
internal data class RouteStep(val type: RouteStepType, val at: RoutePoint, val path: List<RoutePoint> = emptyList())

@Serializable
internal data class SecretRoute(val steps: List<RouteStep>, val enabled: Boolean = true)

internal data class SecretRoutePack(val rooms: Map<String, SecretRoute> = emptyMap()) {
    val stepCount get() = rooms.values.sumOf { it.steps.size }

    operator fun get(room: String): SecretRoute? = rooms[room]

    fun with(room: String, route: SecretRoute) = SecretRoutePack(rooms + (room to route))

    fun without(room: String) = SecretRoutePack(rooms - room)

    fun merged(other: SecretRoutePack) = SecretRoutePack(rooms + other.rooms)
}

internal fun RoomFrame.relativePoint(world: RoutePoint): RoutePoint {
    val offset = Vec3(world.x - clayX - HALF, world.y, world.z - clayZ - HALF)
    val rotated = rotation.toRoom(offset)
    return RoutePoint(rotated.x + HALF, rotated.y, rotated.z + HALF)
}

internal fun RoomFrame.realPoint(relative: RoutePoint): RoutePoint {
    val rotated = rotation.toWorld(Vec3(relative.x - HALF, relative.y, relative.z - HALF))
    return RoutePoint(rotated.x + clayX + HALF, rotated.y, rotated.z + clayZ + HALF)
}

private const val HALF = 0.5

internal class RouteProgress(val route: SecretRoute) {
    var index = 0
        private set

    val current: RouteStep? get() = route.steps.getOrNull(index)
    val previous: RouteStep? get() = route.steps.getOrNull(index - 1)
    val finished get() = index >= route.steps.size

    fun reach(feet: RoutePoint): Boolean {
        for (candidate in index until route.steps.size) {
            val step = route.steps[candidate]
            if (step.type.secret) return false
            if (step.at.distanceSquared(feet) <= step.type.matchRangeSq) {
                index = candidate + 1
                return true
            }
        }
        return false
    }

    fun collect(type: RouteStepType, at: RoutePoint): Boolean {
        val found = (index until route.steps.size).firstOrNull { candidate ->
            val step = route.steps[candidate]
            step.type == type && step.at.distanceSquared(at) <= type.matchRangeSq
        } ?: return false
        index = found + 1
        return true
    }

    fun skip(): Boolean {
        if (finished) return false
        index++
        return true
    }

    fun reset() {
        index = 0
    }
}

internal class RouteRecorder(private val pointSpacingSq: Double = DEFAULT_SPACING_SQ) {
    private val steps = mutableListOf<RouteStep>()
    private val pending = mutableListOf<RoutePoint>()
    private var lastPoint: RoutePoint? = null

    val recorded: List<RouteStep> get() = steps.toList()
    val pendingPath: List<RoutePoint> get() = pending.toList()

    fun sample(feet: RoutePoint) {
        val last = lastPoint
        if (last != null && last.distanceSquared(feet) < pointSpacingSq) return
        addPoint(feet)
    }

    fun teleport(from: RoutePoint, to: RoutePoint, type: RouteStepType): Boolean {
        if (full) return false
        if (lastPoint != from) addPoint(from)
        addStep(type, to)
        lastPoint = to
        return true
    }

    fun secret(type: RouteStepType, at: RoutePoint): Boolean {
        if (full || steps.any { it.type == type && it.at.distanceSquared(at) <= type.matchRangeSq }) return false
        addStep(type, at)
        return true
    }

    private val full get() = steps.size >= SecretRouteCodec.MAX_STEPS

    fun undo(): RouteStep? {
        val removed = steps.removeLastOrNull() ?: return null
        pending.addAll(0, removed.path)
        while (pending.size > SecretRouteCodec.MAX_POINTS) pending.removeAt(0)
        return removed
    }

    fun finish(): SecretRoute? = steps.takeIf { it.isNotEmpty() }?.let { SecretRoute(it.toList()) }

    private fun addPoint(point: RoutePoint) {
        if (pending.size >= SecretRouteCodec.MAX_POINTS) pending.removeAt(0)
        pending += point.rounded()
        lastPoint = point
    }

    private fun addStep(type: RouteStepType, at: RoutePoint) {
        steps += RouteStep(type, at.rounded(), pending.toList())
        pending.clear()
    }

    companion object {
        const val DEFAULT_SPACING_SQ = 2.25
    }
}
