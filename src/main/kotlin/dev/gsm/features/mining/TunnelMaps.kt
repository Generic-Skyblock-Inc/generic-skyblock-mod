package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.general.navigation.IslandGraphParser
import dev.gsm.features.general.navigation.LevelWalkProbe
import dev.gsm.features.general.navigation.RouteOptimizer
import dev.gsm.features.general.navigation.WalkGuide
import dev.gsm.features.general.navigation.WalkLead
import dev.gsm.features.general.navigation.movementProfile
import dev.gsm.features.general.navigation.toGraphVec
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.util.InputUtil
import dev.gsm.util.WaypointMarks
import dev.gsm.util.WaypointMarks.Mark
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.ARGB
import kotlin.math.floor

@GsmFeature
internal object TunnelMaps : Feature(
    "tunnel_maps", "Tunnel Maps", "routes to glacite tunnels spots", Category.MINING,
    setOf(SkyBlockIsland.DWARVEN_MINES, SkyBlockIsland.GLACITE_TUNNELS),
) {
    private val target = dropdown("target", "Target", TunnelMapsLogic.targets, TunnelMapsLogic.COMMISSION)
        .describedAs("uses your first unfinished gemstone commission")
    private val nextSpot = keybind("next_spot", "Next Spot Key")
    private val gemstoneColors = toggle("gemstone_colors", "Gemstone Path Colors", true)
    private val pathColor = color("path_color", "Path Color", ARGB.opaque(DEFAULT_COLOR))
    private val pathWidth = slider("path_width", "Path Width", 3.0, 1.0..8.0)

    private val graphText by lazy {
        checkNotNull(TunnelMaps::class.java.getResourceAsStream(GRAPH_RESOURCE)) { "Missing $GRAPH_RESOURCE" }
            .use { it.readBytes().decodeToString() }
    }
    private val graph by lazy { TunnelMapsLogic.parse(graphText) }
    private val walkGraph by lazy { IslandGraphParser.parse(graphText) }
    private val routeHolder = lazy { TunnelMapsLogic.Route(graph) }
    private val route by routeHolder

    @Volatile
    private var shown: Shown? = null
    private var wasInTunnels = false
    private var ticks = 0

    private class Shown(val path: TunnelMapsLogic.Path, val goal: Mark, val color: Int, val lead: WalkLead)

    init {
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled }) { tick(it.client) }
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (event.consumed || Minecraft.getInstance().gui.screen() != null) return@listen
            if (!InputUtil.matchesKey(nextSpot.value, event.key)) return@listen
            if (shown == null) return@listen
            route.skip(nowMs())
            event.consume()
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun tick(client: Minecraft) {
        val player = client.player
        val state = GsmMod.skyBlock
        if (player == null || !state.inSkyBlock || CommissionWaypointsLogic.region(state.island, state.area) != CommissionWaypointsLogic.Region.GLACITE) {
            if (wasInTunnels) clear()
            return
        }
        wasInTunnels = true
        if (ticks++ % UPDATE_TICKS != 0) return
        val name = when (val selected = target.value) {
            TunnelMapsLogic.COMMISSION -> TunnelMapsLogic.commissionTarget(state.commissions, graph.locations.keys)
            else -> selected
        }
        val path = route.update(name, player.x, player.y, player.z, nowMs())
        shown = path?.let { found ->
            val goal = found.goal
            val color = ARGB.opaque(goal.color?.takeIf { gemstoneColors.value } ?: pathColor.value)
            val position = Position(floor(goal.x).toInt(), floor(goal.y).toInt(), floor(goal.z).toInt())
            Shown(found, Mark(position, goal.name.orEmpty(), color), color, leadTo(found, player))
        }
    }

    private fun leadTo(path: TunnelMapsLogic.Path, player: LocalPlayer): WalkLead {
        val current = shown
        val kept = current?.lead?.takeIf {
            val shorter = path !== current.path && it.rejoined && path.distance + WORTH_SWITCHING < it.remaining
            current.path.goal.id == path.goal.id && it.strayed < REPLAN_DISTANCE && !shorter
        }
        if (kept != null) return kept.also { it.update(player) }
        val probe = LevelWalkProbe(player.level() as ClientLevel)
        val node = walkGraph.nodes.first { it.id == path.goal.id }
        val planned = RouteOptimizer.planRoute(
            walkGraph, WalkGuide.headBlock(player.position().toGraphVec()), node.position, listOf(node), probe, movementProfile(player), checkWarps = false,
        )
        return WalkLead(probe, player, planned.stops, planned.breaks, previous = current?.lead)
    }

    private fun render(event: WorldRenderEvent) {
        val current = shown ?: return
        current.lead.render(event, current.color, pathWidth.value.toFloat())
        WaypointMarks.render(event, listOf(current.goal), WaypointMarks.Style.BOX, beacon = true)
    }

    private fun clear() {
        shown = null
        wasInTunnels = false
        ticks = 0
        if (routeHolder.isInitialized()) route.reset()
    }

    private const val GRAPH_RESOURCE = "/assets/gsm/mining/glacite_tunnels_graph.json"
    private const val UPDATE_TICKS = 2
    private const val REPLAN_DISTANCE = 7.0
    private const val WORTH_SWITCHING = 8.0
    private const val DEFAULT_COLOR = 0x55FFFF
}
