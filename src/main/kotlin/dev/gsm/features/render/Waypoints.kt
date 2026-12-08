package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.GsmUiBridge
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.GizmoDepth
import dev.gsm.util.InputUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.util.ARGB
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object Waypoints : Feature(
    "waypoints", "Waypoints", "marks shared coordinates", Category.RENDER,
) {
    private val fromChat = group(CHAT) {
        toggle("read_chat", "Chat Waypoints", true).describedAs("marks coordinates people send in chat")
    }
    private val ttl = group(CHAT) { slider("chat_lifetime", "Chat Lifetime (s)", 60.0, 5.0..300.0) }
    private val maxDistance = group(LOOK) { slider("max_distance", "Render Distance", 256.0, 32.0..512.0) }
    private val beacon = group(LOOK) { toggle("beacon", "Beacon Line") }
    private val tint = group(LOOK) { color("color", "Waypoint Color", 0xFF8AD5AF.toInt()) }
    private val throughWalls = group(LOOK) { toggle("through_walls", "Show Through Walls", true) }
    private val removeOnArrival = toggle("remove_on_arrival", "Remove When You Reach It")
    private val showGroups = group(GROUPS) { toggle("show_groups", "Show Saved Groups", true) }
    private val numberGroupPoints = group(GROUPS) { toggle("number_points", "Number Group Waypoints") }

    init {
        group(GROUPS) {
            action("edit", "Edit Waypoints") { Minecraft.getInstance().schedule(GsmUiBridge::openWaypoints) }
                .describedAs("groups, routes, import and export")
            action("import_clipboard", "Import from Clipboard", ::reportClipboardImport)
                .describedAs("takes skyblocker, skytils, firmament and coleweight waypoints")
        }
    }

    private val routeReach = group(ROUTES) { slider("route_reach", "Next Point Distance", 3.0, 1.0..10.0) }
        .describedAs("how close you get before an ordered route moves on")
    private val nextPointKey = group(ROUTES) { keybind("next_point_key", "Next Point Key") }
    private val previousPointKey = group(ROUTES) { keybind("previous_point_key", "Previous Point Key") }
    private val nearestPointKey = group(ROUTES) { keybind("nearest_point_key", "Skip to Nearest Point Key") }
    private val routes = WaypointRoutes()
    val library by lazy {
        val paths = GsmPaths.default
        WaypointLibrary(WaypointGroupStore(paths.resolveFile(paths.waypointGroupsFile)), routes::reset)
    }

    @Volatile
    private var waypoints = emptyList<WaypointParser.Waypoint>()

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && fromChat.value) {
                WaypointParser.parse(event.plain, nowMs(), (ttl.value * 1_000).toLong())?.let(::add)
            }
        }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val now = nowMs()
            if (waypoints.any { !it.isActive(now) }) waypoints = active(now)
            val player = event.client.player
            if (removeOnArrival.value && player != null && waypoints.any { it.reachedFrom(player.x, player.y, player.z) }) {
                waypoints = waypoints.filterNot { it.reachedFrom(player.x, player.y, player.z) }
            }
            if (player != null) {
                for (route in routesHere()) routes.advanceIfReached(route, player.x, player.y, player.z, routeReach.value)
            }
        }
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (event.consumed || Minecraft.getInstance().gui.screen() != null) return@listen
            val step = when {
                InputUtil.matchesKey(nextPointKey.value, event.key) -> RouteStep.NEXT
                InputUtil.matchesKey(previousPointKey.value, event.key) -> RouteStep.PREVIOUS
                InputUtil.matchesKey(nearestPointKey.value, event.key) -> RouteStep.NEAREST
                else -> return@listen
            }
            if (stepRoutes(step).isNotEmpty()) event.consume()
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> {
            clear()
            routes.reset()
        }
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

    fun remove(waypoint: WaypointParser.Waypoint): Boolean {
        val remaining = waypoints - waypoint
        if (remaining.size == waypoints.size) return false
        waypoints = remaining
        return true
    }

    fun active(now: Long = nowMs()): List<WaypointParser.Waypoint> = waypoints.filter { it.isActive(now) }

    fun currentIsland(): String? = if (GsmMod.skyBlock.inSkyBlock) IslandModes.mode(GsmMod.skyBlock.island) else null

    fun groupsHere(): List<WaypointGroup> = currentIsland()?.let(library::on).orEmpty()

    fun groupNames(): List<String> = groupsHere().map { it.name }

    fun addToGroup(name: String, position: WaypointParser.Position, label: String?): WaypointGroup {
        require(position.valid) { "invalid position" }
        return editHere { book, island ->
            book.addPoint(island, name, SavedWaypoint(position.x, position.y, position.z, label?.let(WaypointParser::cleanLabel)))
        }
    }

    fun saveActiveAsGroup(name: String): WaypointGroup {
        val markers = active()
        require(markers.isNotEmpty()) { "no waypoints to save" }
        return editHere { book, island ->
            markers.map { book.addPoint(island, name, SavedWaypoint(it.position.x, it.position.y, it.position.z, it.label)) }.last()
        }
    }

    fun toggleGroup(name: String): WaypointGroup = changeHere(name) { it.copy(enabled = !it.enabled) }

    fun toggleOrdered(name: String): WaypointGroup = changeHere(name) { it.copy(ordered = !it.ordered) }

    fun removeGroup(name: String): WaypointGroup = editHere { book, island ->
        book.remove(island, name) ?: throw IllegalArgumentException("no group $name here")
    }

    fun stepRoutes(step: RouteStep): List<Pair<WaypointGroup, RouteStop>> {
        val player = Minecraft.getInstance().player ?: return emptyList()
        return routesHere().mapNotNull { route -> routes.step(route, step, player.x, player.y, player.z)?.let { route to it } }
    }

    private fun routesHere(): List<WaypointGroup> =
        if (showGroups.value) groupsHere().filter { it.enabled && it.ordered && it.waypoints.isNotEmpty() } else emptyList()

    fun exportGroups(format: WaypointFormat, name: String?): Pair<String, Int> {
        val here = groupsHere()
        val chosen = if (name == null) here else listOfNotNull(here.firstOrNull { it.name.equals(name.trim(), true) })
        require(chosen.isNotEmpty()) { if (name == null) "no saved groups here" else "no group $name here" }
        return WaypointFormats.encode(format, chosen) to chosen.sumOf { it.waypoints.size }
    }

    fun importFromClipboard(): String =
        WaypointLibrary.importSummary(library.import(Minecraft.getInstance().keyboardHandler.clipboard, currentIsland()))

    private fun changeHere(name: String, change: (WaypointGroup) -> WaypointGroup): WaypointGroup = editHere { book, island ->
        book.change(island, name, change) ?: throw IllegalArgumentException("no group $name here")
    }

    private fun <T> editHere(change: (WaypointGroupBook, String) -> T): T {
        val island = currentIsland() ?: throw IllegalStateException("join skyblock to edit waypoint groups")
        return library.edit { change(it, island) }
    }

    private fun reportClipboardImport() {
        try {
            ClientFeedback.sendClientMessage(importFromClipboard())
        } catch (error: IllegalArgumentException) {
            ClientFeedback.sendClientError(error.message ?: "invalid waypoints")
        } catch (error: IllegalStateException) {
            ClientFeedback.sendClientError(error.message ?: "couldnt import waypoints")
        }
    }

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
        val groups = if (showGroups.value) groupsHere().filter { it.enabled } else emptyList()
        if (markers.isEmpty() && groups.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        val labelHeight = 1.0
        val labelScaleOrigin = camera.add(0.0, labelHeight, 0.0)
        val maxDistanceSquared = maxDistance.value * maxDistance.value
        val color = ARGB.opaque(tint.value)
        val fill = ColorUtil.withAlpha(color, 0x26)
        val depth = if (throughWalls.value) GizmoDepth.THROUGH_WALLS else GizmoDepth.TESTED
        WorldRenderUtil.drawGizmos(event.context, depth) {
            fun mark(position: WaypointParser.Position, name: String, stroke: Int, fill: Int) {
                val (x, y, z) = position
                val centerX = x + 0.5
                val centerY = y + 0.5
                val centerZ = z + 0.5
                if (camera.distanceToSqr(centerX, centerY, centerZ) > maxDistanceSquared) return
                WorldRenderUtil.emitBlockBox(this, x, y, z, stroke, fill)
                WorldRenderUtil.emitDistanceText(this, labelScaleOrigin, centerX, centerY + labelHeight, centerZ, name, stroke)
                if (beacon.value) WorldRenderUtil.emitBeacon(this, centerX, centerY, centerZ, stroke, height = 48.0, lineWidth = 1.5f)
            }
            for (marker in markers) mark(marker.position, marker.name, color, fill)
            for (group in groups) {
                val groupColor = ARGB.opaque(group.color)
                val groupFill = ColorUtil.withAlpha(groupColor, 0x26)
                if (group.ordered) {
                    val route = routes.view(group, camera.x, camera.y, camera.z) ?: continue
                    val next = route.next
                    if (next != null) {
                        val nextColor = ColorUtil.withAlpha(groupColor, 0x80)
                        mark(next.point.position, next.label(group.name), nextColor, ColorUtil.withAlpha(groupColor, 0x14))
                        addLine(center(route.current.point), center(next.point), nextColor, 2f)
                    }
                    mark(route.current.point.position, route.current.label(group.name), groupColor, groupFill)
                    continue
                }
                for ((index, point) in group.waypoints.withIndex()) {
                    val name = point.name ?: group.name
                    mark(point.position, if (numberGroupPoints.value) "${index + 1}. $name" else name, groupColor, groupFill)
                }
            }
        }
    }

    private const val CHAT = "Chat"
    private const val LOOK = "Rendering"
    private const val GROUPS = "Groups"
    private const val ROUTES = "Routes"

    private fun center(point: SavedWaypoint) = Vec3(point.x + 0.5, point.y + 0.5, point.z + 0.5)
}
