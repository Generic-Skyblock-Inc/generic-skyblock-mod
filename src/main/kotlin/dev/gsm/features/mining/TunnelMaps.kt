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
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.util.InputUtil
import dev.gsm.util.WaypointMarks
import dev.gsm.util.WaypointMarks.Mark
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.util.ARGB
import net.minecraft.world.phys.Vec3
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

    private val graph by lazy {
        val text = checkNotNull(TunnelMaps::class.java.getResourceAsStream(GRAPH_RESOURCE)) { "Missing $GRAPH_RESOURCE" }
            .use { it.readBytes().decodeToString() }
        TunnelMapsLogic.parse(text)
    }
    private val routeHolder = lazy { TunnelMapsLogic.Route(graph) }
    private val route by routeHolder

    @Volatile
    private var shown: Shown? = null
    private var wasInTunnels = false
    private var ticks = 0

    private data class Shown(val points: List<Vec3>, val goal: Mark, val color: Int)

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
            Shown(found.nodes.map { Vec3(it.x + 0.5, it.y + 0.5, it.z + 0.5) }, Mark(position, goal.name.orEmpty(), color), color)
        }
    }

    private fun render(event: WorldRenderEvent) {
        val current = shown ?: return
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitPolyline(this, current.points, current.color, lineWidth = pathWidth.value.toFloat())
        }
        WaypointMarks.render(event, listOf(current.goal), WaypointMarks.Style.BOX, beacon = true)
    }

    private fun clear() {
        shown = null
        wasInTunnels = false
        ticks = 0
        if (routeHolder.isInitialized()) route.reset()
    }

    private const val GRAPH_RESOURCE = "/assets/gsm/mining/glacite_tunnels_graph.json"
    private const val UPDATE_TICKS = 5
    private const val DEFAULT_COLOR = 0x55FFFF
}
