package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.util.ARGB

internal object Waypoints : Feature(
    "waypoints", "Waypoints", "marks shared coordinates", Category.RENDER,
) {
    private val fromChat = group(CHAT) {
        toggle("read_chat", "Chat waypoints", true).describedAs("marks coordinates people send in chat")
    }
    private val ttl = group(CHAT) { slider("chat_lifetime", "Chat lifetime (s)", 60.0, 5.0..300.0) }
    private val maxDistance = group(LOOK) { slider("max_distance", "Render distance", 256.0, 32.0..512.0) }
    private val beacon = group(LOOK) { toggle("beacon", "Beacon line") }
    private val tint = group(LOOK) { color("color", "Waypoint color", 0xFF8AD5AF.toInt()) }

    @Volatile
    private var waypoints = emptyList<WaypointParser.Waypoint>()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && fromChat.value) {
                WaypointParser.parse(event.plain, nowMs(), (ttl.value * 1_000).toLong())?.let(::add)
            }
        }
        listen<ClientTickEvent>(GsmMod.events) {
            val now = nowMs()
            if (waypoints.any { !it.isActive(now) }) waypoints = active(now)
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() {
        waypoints = waypoints.filter { it.expiresAt == null }
    }

    fun addManual(position: WaypointParser.Position, label: String?): WaypointParser.Waypoint {
        require(position.valid)
        return WaypointParser.Waypoint(position, label?.let(WaypointParser::cleanLabel), null, null).also(::add)
    }

    fun clear() {
        waypoints = emptyList()
    }

    fun active(now: Long = nowMs()): List<WaypointParser.Waypoint> = waypoints.filter { it.isActive(now) }

    private fun add(waypoint: WaypointParser.Waypoint) {
        val current = active()
        val atPosition = current.firstOrNull { it.position == waypoint.position }
        if (atPosition != null && atPosition.expiresAt == null && waypoint.expiresAt != null) return
        val remaining = current.filterNot { it.position == waypoint.position }
        if (waypoint.expiresAt != null && remaining.count { it.expiresAt != null } >= 64) {
            val oldestChatMarker = remaining.first { it.expiresAt != null }
            waypoints = (remaining - oldestChatMarker) + waypoint
        } else {
            waypoints = remaining + waypoint
        }
    }

    private fun render(event: WorldRenderEvent) {
        val markers = active()
        if (markers.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        val labelHeight = 1.0
        val labelScaleOrigin = camera.add(0.0, labelHeight, 0.0)
        val maxDistanceSquared = maxDistance.value * maxDistance.value
        val color = ARGB.opaque(tint.value)
        val fill = ColorUtil.withAlpha(color, 0x26)
        WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
            for (marker in markers) {
                val (x, y, z) = marker.position
                val centerX = x + 0.5
                val centerY = y + 0.5
                val centerZ = z + 0.5
                if (camera.distanceToSqr(centerX, centerY, centerZ) > maxDistanceSquared) continue
                WorldRenderUtil.emitBlockBox(this, x, y, z, color, fill)
                WorldRenderUtil.emitDistanceText(this, labelScaleOrigin, centerX, centerY + labelHeight, centerZ, marker.name, color)
                if (beacon.value) WorldRenderUtil.emitBeacon(this, centerX, centerY, centerZ, color, height = 48.0, lineWidth = 1.5f)
            }
        }
    }

    private const val CHAT = "Chat"
    private const val LOOK = "Rendering"
}
