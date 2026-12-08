package dev.gsm.features.dungeons.pathfinding

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.DungeonState
import dev.gsm.features.dungeons.SecretWaypointLogic.SecretRoom
import dev.gsm.features.dungeons.SecretWaypoints
import dev.gsm.features.dungeons.routes.SecretRoutes
import dev.gsm.util.WorldRenderUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.util.ARGB
import net.minecraft.world.phys.Vec3
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

@GsmFeature
internal object SecretPathfinding : Feature(
    "secret_pathfinding", "Secret Pathfinding", "shows a path to the nearest secret waypoint",
    Category.DUNGEONS, islands = setOf(SkyBlockIsland.CATACOMBS),
) {
    private val pathColor = group("Rendering") { color("path_color", "Path", 0x55FFAA) }
    private val lineWidth = group("Rendering") { slider("line_width", "Line Width", 2.0, 1.0..5.0) }
    private const val MAX_EXPANDED = 20_000
    private const val CAPTURE_CELLS_PER_TICK = 32_768
    private const val REFRESH_TICKS = 20L
    private const val BAND_MARGIN = 4
    private const val BAND_SLACK = 6
    private const val SECRET_REACH = 3.5
    private const val STICKY_RADIUS_SQ = 4.0
    private const val SWITCH_MARGIN = 4.0
    private const val PATH_LIFT = 0.1
    private const val LOW_FLOOR_HEIGHT = 0.5

    private data class SearchKey(val grid: WalkGrid, val start: GridPos, val target: GridPos)

    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private var tick = 0L
    private var run = -1
    private var grid: WalkGrid? = null
    private var capture: LevelGridCapture? = null
    private var refreshAt = 0L
    private var target: Vec3? = null
    private var lastSearch: SearchKey? = null
    private var search: Job? = null
    private var generation = 0

    @Volatile
    private var path = emptyList<Vec3>()

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val player = event.client.player ?: return@listen
            val level = event.client.level ?: return@listen
            if (run != DungeonState.run) {
                reset()
                run = DungeonState.run
            }
            tick++
            update(level, player)
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { reset() }
    }

    override fun onDisable() = reset()

    private fun reset() {
        clearSearch()
        grid = null
        capture = null
        refreshAt = 0L
        target = null
    }

    private fun clearSearch() {
        if (lastSearch == null) return
        generation++
        search?.cancel()
        search = null
        lastSearch = null
        path = emptyList()
    }

    private fun update(level: ClientLevel, player: LocalPlayer) {
        val progress = DungeonState.progress ?: return reset()
        if (progress.bossEntered || DungeonState.runFinished || SecretRoutes.guidingCurrentRoom()) return reset()
        val room = SecretWaypoints.currentSecretRoom()?.takeIf { it.includes(player.blockX, player.blockZ) } ?: return reset()
        val secret = chooseTarget(player.position(), SecretWaypoints.unfoundSecretSpots()) ?: return reset()
        val goalCell = GridPos(floor(secret.x).toInt(), floor(secret.y).toInt(), floor(secret.z).toInt())
        if (lastSearch?.target != goalCell) clearSearch()
        target = secret
        val needed = neededBounds(level, room, player.blockY, floor(secret.y).toInt())
        val current = refreshGrid(level, needed) ?: return clearSearch()
        val start = WalkPathfinder.findStart(current, player.blockX, player.blockY, player.blockZ) ?: return clearSearch()
        val key = SearchKey(current, start, goalCell)
        if (key == lastSearch || search?.isActive == true) return
        lastSearch = key
        launchSearch(current, start, WalkTarget(secret.x, secret.y, secret.z, SECRET_REACH))
    }

    private fun chooseTarget(from: Vec3, candidates: List<Vec3>): Vec3? {
        val nearest = candidates.minByOrNull(from::distanceToSqr) ?: return null
        val previous = target ?: return nearest
        val kept = candidates.minByOrNull(previous::distanceToSqr)?.takeIf { previous.distanceToSqr(it) <= STICKY_RADIUS_SQ }
            ?: return nearest
        return if (from.distanceTo(nearest) + SWITCH_MARGIN < from.distanceTo(kept)) nearest else kept
    }

    private fun neededBounds(level: ClientLevel, room: SecretRoom, playerY: Int, secretY: Int): GridBounds =
        LevelGridCapture.clampToLevel(
            level,
            GridBounds(
                room.minX, min(playerY, secretY) - BAND_MARGIN, room.minZ,
                room.maxX, max(playerY, secretY) + BAND_MARGIN, room.maxZ,
            ),
        )

    private fun refreshGrid(level: ClientLevel, needed: GridBounds): WalkGrid? {
        if (capture?.bounds?.covers(needed) == false) capture = null
        val latest = grid?.takeIf { it.bounds.covers(needed) }
        if (capture == null && (latest == null || tick >= refreshAt)) {
            val slack = needed.copy(minY = needed.minY - BAND_SLACK, maxY = needed.maxY + BAND_SLACK)
            capture = LevelGridCapture(level, LevelGridCapture.clampToLevel(level, slack))
        }
        val captured = capture?.advance(CAPTURE_CELLS_PER_TICK) ?: return latest
        capture = null
        grid = captured
        refreshAt = tick + REFRESH_TICKS
        return captured
    }

    private fun launchSearch(grid: WalkGrid, start: GridPos, goal: WalkTarget) {
        val searchGeneration = generation
        val client = Minecraft.getInstance()
        search = worker.launch {
            val points = WalkPathfinder.find(grid, start, goal, MAX_EXPANDED) { ensureActive() }
                ?.let { renderPoints(grid, it) }.orEmpty()
            client.execute {
                if (searchGeneration == generation) path = points
            }
        }
    }

    private fun renderPoints(grid: WalkGrid, found: WalkPath): List<Vec3> = found.corners().map { node ->
        val floorHeight = if (grid[node.x, node.y, node.z] == BlockKind.LOW_FLOOR) LOW_FLOOR_HEIGHT else 0.0
        Vec3(node.x + 0.5, node.y + floorHeight + PATH_LIFT, node.z + 0.5)
    }

    private fun render(event: WorldRenderEvent) {
        if (run != DungeonState.run || DungeonState.runFinished || DungeonState.progress?.bossEntered != false) return
        val shown = path
        if (shown.size < 2) return
        val color = ARGB.opaque(pathColor.value)
        val width = lineWidth.value.toFloat()
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitPolyline(this, shown, color, width)
        }
    }

    internal fun close() = worker.cancel()
}
