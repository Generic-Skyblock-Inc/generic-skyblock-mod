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
import dev.gsm.features.general.navigation.GraphVec
import dev.gsm.features.general.navigation.LevelWalkProbe
import dev.gsm.features.general.navigation.MovementProfile
import dev.gsm.features.general.navigation.PathRenderer
import dev.gsm.features.general.navigation.Resume
import dev.gsm.features.general.navigation.WalkCell
import dev.gsm.features.general.navigation.WalkFinder
import dev.gsm.features.general.navigation.WalkLine
import dev.gsm.features.general.navigation.WalkMove
import dev.gsm.features.general.navigation.WalkProbe
import dev.gsm.features.general.navigation.WalkShaper
import dev.gsm.features.general.navigation.WalkTrail
import dev.gsm.features.general.navigation.toGraphVec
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
    private const val STRAY_DISTANCE = 1.5
    private const val CHECK_TICKS = 2L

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

    private var probe: LevelWalkProbe? = null
    private var shown: PathRenderer? = null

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
        probe = null
    }

    private fun clearSearch() {
        if (lastSearch == null) return
        generation++
        search?.cancel()
        search = null
        lastSearch = null
        shown = null
    }

    private fun update(level: ClientLevel, player: LocalPlayer) {
        val progress = DungeonState.progress ?: return reset()
        if (progress.bossEntered || DungeonState.runFinished || SecretRoutes.guidingCurrentRoom()) return reset()
        val room = SecretWaypoints.currentSecretRoom()?.takeIf { it.includes(player.blockX, player.blockZ) } ?: return reset()
        val secret = chooseTarget(player.position(), SecretWaypoints.unfoundSecretSpots()) ?: return reset()
        val goalCell = GridPos(floor(secret.x).toInt(), floor(secret.y).toInt(), floor(secret.z).toInt())
        if (lastSearch?.target != goalCell) clearSearch()
        target = secret
        val walk = probe?.takeIf { it.level === level } ?: LevelWalkProbe(level).also { probe = it }
        val trail = shown?.trail
        if (tick % CHECK_TICKS == 0L) trail?.check(walk.also { it.refresh() })
        val needed = neededBounds(level, room, player.blockY, floor(secret.y).toInt())
        val current = refreshGrid(level, needed) ?: return clearSearch()
        val start = WalkPathfinder.findStart(current, player.blockX, player.blockY, player.blockZ) ?: return clearSearch()
        val key = SearchKey(current, start, goalCell)
        if (key == lastSearch || search?.isActive == true) return
        if (trail != null && current === lastSearch?.grid && trail.strayed < STRAY_DISTANCE && !trail.blocked) return
        lastSearch = key
        launchSearch(current, start, WalkTarget(secret.x, secret.y, secret.z, SECRET_REACH), walk)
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

    private fun launchSearch(grid: WalkGrid, start: GridPos, goal: WalkTarget, walk: WalkProbe) {
        val searchGeneration = generation
        val client = Minecraft.getInstance()
        search = worker.launch {
            val found = WalkPathfinder.find(grid, start, goal, MAX_EXPANDED) { ensureActive() }
            client.execute {
                if (searchGeneration == generation) show(found?.let { shapeWalk(it, walk) }, goal)
            }
        }
    }

    private fun show(line: WalkLine?, goal: WalkTarget) {
        val trail = shown?.trail
        shown = when {
            line == null || line.size < 2 -> null
            trail == null -> PathRenderer(WalkTrail(line), GraphVec(goal.x, goal.y, goal.z))
            else -> shown.also { trail.show(line, keepProgress = false) }
        }
    }

    internal fun shapeWalk(found: WalkPath, walk: WalkProbe): WalkLine {
        val cells = found.nodes.mapIndexed { index, node ->
            val before = found.nodes.getOrNull(index - 1)
            val climbs = before != null && before.x == node.x && before.z == node.z
            WalkCell(node.x, node.y, node.z, if (climbs) WalkMove.CLIMB else WalkMove.WALK)
        }
        val finder = WalkFinder(walk, MovementProfile.DEFAULT).also { it.startSearch(0) }
        return WalkLine(WalkShaper(finder).shape(Resume(cells)).points)
    }

    private fun render(event: WorldRenderEvent) {
        if (run != DungeonState.run || DungeonState.runFinished || DungeonState.progress?.bossEntered != false) return
        val current = shown ?: return
        val walk = probe ?: return
        val player = Minecraft.getInstance().player ?: return
        val feet = player.getPosition(event.tickDelta).toGraphVec()
        val eye = player.getEyePosition(event.tickDelta).toGraphVec()
        current.follow(feet, eye, eye, startFromEye = false, walk, System.nanoTime())
        current.renderLine(event.context, eye, ARGB.opaque(pathColor.value), lineWidth.value.toFloat(), PathRenderer.MAX_DISTANCE)
    }

    internal fun close() = worker.cancel()
}
