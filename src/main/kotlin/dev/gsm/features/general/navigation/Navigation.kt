package dev.gsm.features.general.navigation

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.tags.BlockTags
import net.minecraft.tags.FluidTags
import net.minecraft.util.ARGB
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.phys.HitResult
import java.util.IdentityHashMap
import kotlin.math.floor
import kotlin.math.roundToInt

@GsmFeature
internal object Navigation : Feature(
    "navigation", "Navigation", "draws paths to npcs with /gsm nav", Category.GENERAL,
    defaultEnabled = true,
) {
    private val pathColor = color("path_color", "Path Color", ARGB.opaque(DEFAULT_COLOR))
    private val lineWidth = slider("line_width", "Line Width", 6.0, 2.0..10.0)
    private val startFromEye = toggle("start_from_eye", "Start From Crosshair")
        .describedAs("starts the path in front of your crosshair")
    private val throughWalls = toggle("through_walls", "Show Through Walls")
        .describedAs("draws the path through blocks")
    private val showTargetLabel = toggle("show_target_label", "Target Label", true)

    private class ActiveNavigation(
        val island: SkyBlockIsland,
        val label: String,
        var target: GraphVec,
        var goalNode: IslandGraphNode?,
        val allowRerouting: Boolean,
        var routePoints: List<GraphVec>,
        var hardBreaks: BooleanArray,
        var lastTightenPos: GraphVec,
        var lastProfile: MovementProfile,
        var renderer: PathRenderer,
    )

    private sealed interface PendingNavigation {
        val island: SkyBlockIsland
        val expiresAt: Long

        data class Query(override val island: SkyBlockIsland, val query: String, override val expiresAt: Long) : PendingNavigation
        data class Target(override val island: SkyBlockIsland, val target: NavTarget, override val expiresAt: Long) : PendingNavigation
        data class Coordinates(override val island: SkyBlockIsland, val label: String, val position: GraphVec, override val expiresAt: Long) : PendingNavigation
    }

    private class ClientLevelWalkProbe(
        private val level: ClientLevel,
        private val player: LocalPlayer,
    ) : WalkProbe {
        private var lastChunkX = Int.MIN_VALUE
        private var lastChunkZ = Int.MIN_VALUE
        private var lastChunk: LevelChunk? = null

        override fun cell(x: Int, y: Int, z: Int): CellKind {
            if (y < level.minY || y > level.maxY) return CellKind.SOLID
            val cx = x shr 4
            val cz = z shr 4
            val chunk = if (cx == lastChunkX && cz == lastChunkZ) {
                lastChunk
            } else {
                lastChunkX = cx
                lastChunkZ = cz
                level.chunkSource.getChunk(cx, cz, ChunkStatus.FULL, false).also { lastChunk = it }
            } ?: return CellKind.UNLOADED
            val section = chunk.getSection(chunk.getSectionIndex(y))
            if (section.hasOnlyAir()) return CellKind.OPEN
            return classifyBlockState(section.getBlockState(x and 15, y and 15, z and 15))
        }

        override fun canSee(from: GraphVec, to: GraphVec): Boolean {
            if (from.distanceSq(to) > MAX_VIEW_DISTANCE_SQ) return false
            val hit = level.clip(ClipContext(from.toVec3(), to.toVec3(), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
            return hit.type == HitResult.Type.MISS
        }
    }

    private val hazardBlocks = setOf(
        Blocks.MAGMA_BLOCK, Blocks.CACTUS, Blocks.COBWEB, Blocks.SWEET_BERRY_BUSH, Blocks.POWDER_SNOW, Blocks.WITHER_ROSE,
    )
    private val stateCache = IdentityHashMap<BlockState, CellKind>()

    private fun classifyBlockState(state: BlockState): CellKind = stateCache.getOrPut(state) {
        if (state.fluidState.`is`(FluidTags.LAVA) || state.`is`(BlockTags.FIRE) || state.block in hazardBlocks) {
            return@getOrPut CellKind.HAZARD
        }
        if (state.`is`(BlockTags.CLIMBABLE)) return@getOrPut CellKind.CLIMB
        val shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)
        if (shape.isEmpty) {
            return@getOrPut if (state.fluidState.`is`(FluidTags.WATER)) CellKind.WATER else CellKind.OPEN
        }
        val top = shape.max(Direction.Axis.Y)
        when {
            top <= LOW_FLOOR_TOP -> CellKind.LOW_SOLID
            top <= FULL_TOP -> CellKind.SOLID
            else -> CellKind.TALL_SOLID
        }
    }

    @Volatile
    private var active: ActiveNavigation? = null
    private var pending: PendingNavigation? = null
    private var closestNodeIdx = -1
    private var lastPreloadedIsland: SkyBlockIsland = SkyBlockIsland.UNKNOWN
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { onWorldChange() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearAll() }
    }

    override fun onDisable() = clearAll()

    @GsmCommand
    internal fun navCommand(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("nav", "draws a path to an npc or to x y z")
        .executes { context -> showStatus(context) }
        .then(literal("stop", "stops navigating").executes { context -> stopFromCommand(context) })
        .then(literal("clear", "stops navigating").executes { context -> stopFromCommand(context) })
        .then(literal("cancel", "stops navigating").executes { context -> stopFromCommand(context) })
        .then(argument("target", StringArgumentType.greedyString())
            .suggests { _, builder ->
                val remaining = builder.remainingLowerCase
                val island = GsmMod.skyBlock.island
                val graph = IslandGraphs.graph(island)
                val candidates = buildList {
                    if (active != null) add("stop")
                    addAll(NavigationLogic.suggestions(island, graph, NeuRepo.index))
                }
                for (candidate in candidates) {
                    if (remaining.isEmpty() || remaining in candidate.lowercase()) {
                        builder.suggest(candidate)
                    }
                }
                builder.buildFuture()
            }
            .executes { context ->
                val raw = StringArgumentType.getString(context, "target")
                navigateCommand(context, raw)
            })

    fun navigateToTarget(target: NavTarget): Boolean {
        if (!enabled) {
            ClientFeedback.sendClientError("turn on navigation first")
            return false
        }
        val state = GsmMod.skyBlock
        if (!state.inSkyBlock || state.island == SkyBlockIsland.UNKNOWN) {
            ClientFeedback.sendClientError("join skyblock to navigate")
            return false
        }
        val player = Minecraft.getInstance().player ?: return false
        val island = state.island
        val graph = IslandGraphs.graph(island)
        if (graph == null && IslandGraphs.hasGraph(island) && (target.island == null || target.island == island)) {
            IslandGraphs.preload(island)
            pending = PendingNavigation.Target(island, target, nowMs() + LOADING_TIMEOUT_MS)
            ClientFeedback.sendClientMessage("loading ${island.displayName.lowercase()} graph for ${target.label}", listOf(target.label))
            return true
        }
        val playerPos = playerBlockPos(player.x, player.eyeY, player.z)
        return applyMatch(NavigationLogic.resolveNpcTarget(target, island, graph, playerPos, NeuRepo.index), island, graph, playerPos)
    }

    val idle: Boolean get() = active == null && pending == null

    fun isHeadedTo(position: GraphVec): Boolean =
        active?.target == position || (pending as? PendingNavigation.Coordinates)?.position == position

    fun navigateToCoordinates(label: String, position: GraphVec): Boolean {
        if (!enabled) return false
        val state = GsmMod.skyBlock
        if (!state.inSkyBlock || state.island == SkyBlockIsland.UNKNOWN) return false
        val player = Minecraft.getInstance().player ?: return false
        startCoordinates(state.island, label, position, playerBlockPos(player.x, player.eyeY, player.z))
        return true
    }

    fun stop(quiet: Boolean = false): Boolean {
        val hadActive = active != null || pending != null
        active = null
        pending = null
        closestNodeIdx = -1
        if (!quiet) {
            if (hadActive) ClientFeedback.sendClientMessage("navigation stopped")
            else ClientFeedback.sendClientError("no navigation active")
        }
        return hadActive
    }

    private fun showStatus(context: CommandContext<FabricClientCommandSource>): Int {
        val current = active
        if (current != null) {
            val dist = current.renderer.remainingDistance.roundToInt()
            ClientFeedback.sendClickable("navigating to ${current.label} (${dist}m), click to stop", "/gsm nav stop")
            return 1
        }
        context.source.sendFeedback(ClientFeedback.chatMessage("usage: /gsm nav <npc>, /gsm nav <x> <y> <z>, /gsm nav stop"))
        return 1
    }

    private fun stopFromCommand(context: CommandContext<FabricClientCommandSource>): Int {
        return if (stop(quiet = false)) 1 else 0
    }

    private fun navigateCommand(context: CommandContext<FabricClientCommandSource>, raw: String): Int {
        if (!enabled) {
            context.source.sendError(ClientFeedback.chatError("turn on navigation first"))
            return 0
        }
        val state = GsmMod.skyBlock
        if (!state.inSkyBlock || state.island == SkyBlockIsland.UNKNOWN) {
            context.source.sendError(ClientFeedback.chatError("join skyblock to navigate"))
            return 0
        }
        val trimmed = raw.trim()
        if (trimmed.equals("stop", ignoreCase = true) || trimmed.equals("clear", ignoreCase = true) || trimmed.equals("cancel", ignoreCase = true)) {
            return stopFromCommand(context)
        }
        val player = context.source.player
        val island = state.island
        val playerPos = playerBlockPos(player.x, player.eyeY, player.z)
        val graph = IslandGraphs.graph(island)

        NavigationLogic.parseCoordinates(trimmed)?.let { coords ->
            startCoordinates(island, "${coords.x.toInt()} ${coords.y.toInt()} ${coords.z.toInt()}", coords, playerPos)
            return 1
        }

        if (graph == null && IslandGraphs.hasGraph(island)) {
            IslandGraphs.preload(island)
            pending = PendingNavigation.Query(island, trimmed, nowMs() + LOADING_TIMEOUT_MS)
            ClientFeedback.sendClientMessage("loading ${island.displayName.lowercase()} graph for $trimmed")
            return 1
        }

        return if (applyMatch(NavigationLogic.resolveQuery(trimmed, island, graph, playerPos, NeuRepo.index), island, graph, playerPos)) 1 else 0
    }

    private fun startCoordinates(island: SkyBlockIsland, label: String, position: GraphVec, playerPos: GraphVec) {
        val graph = IslandGraphs.graph(island)
        if (graph == null && IslandGraphs.hasGraph(island)) {
            IslandGraphs.preload(island)
            pending = PendingNavigation.Coordinates(island, label, position, nowMs() + LOADING_TIMEOUT_MS)
            ClientFeedback.sendClientMessage("loading ${island.displayName.lowercase()} graph")
            return
        }
        startActive(island, label, position, explicitGoals = emptyList(), allowRerouting = false, graph = graph, playerPos = playerPos)
    }

    private fun applyMatch(
        match: NavMatch,
        island: SkyBlockIsland,
        graph: IslandGraph?,
        playerPos: GraphVec,
    ): Boolean = when (match) {
        is NavMatch.LocalGraph -> {
            pending = null
            val goals = if (match.allowRerouting && graph != null) {
                graph.sameNpcNodes(match.label).ifEmpty { listOf(match.node) }
            } else {
                listOf(match.node)
            }
            startActive(island, match.label, match.node.position, goals, match.allowRerouting, graph, playerPos)
            true
        }
        is NavMatch.LocalPosition -> {
            pending = null
            startActive(island, match.label, match.position, explicitGoals = emptyList(), allowRerouting = false, graph = graph, playerPos = playerPos)
            true
        }
        is NavMatch.OtherIsland -> {
            active = null
            pending = PendingNavigation.Target(
                match.island,
                NavTarget(match.label, match.island, match.position),
                nowMs() + CROSS_ISLAND_TIMEOUT_MS,
            )
            IslandGraphs.preload(match.island)
            val islandName = match.island.displayName
            val warp = match.warpCommand
            if (warp != null) {
                ClientFeedback.sendClickable("${match.label} is in $islandName, click to warp /$warp", "/$warp")
            } else {
                ClientFeedback.sendClientMessage("${match.label} is in $islandName", listOf(match.label))
            }
            true
        }
        is NavMatch.Ambiguous -> {
            ClientFeedback.sendClientMessage("multiple matches, click one:")
            for (choice in match.choices) {
                val suffix = when {
                    choice.island != null -> " (${choice.island.displayName})"
                    choice.distance != null -> " (${choice.distance.roundToInt()}m)"
                    else -> ""
                }
                ClientFeedback.sendClickable("${choice.label}$suffix", "/gsm nav ${choice.label}")
            }
            false
        }
        NavMatch.NotFound -> {
            ClientFeedback.sendClientError("no npc or location found")
            false
        }
    }

    private fun startActive(
        island: SkyBlockIsland,
        label: String,
        target: GraphVec,
        explicitGoals: List<IslandGraphNode>,
        allowRerouting: Boolean,
        graph: IslandGraph?,
        playerPos: GraphVec,
    ) {
        val client = Minecraft.getInstance()
        val probe = walkProbe(client)
        val profile = movementProfile(client.player)
        val planned = RouteOptimizer.planRoute(graph, playerPos, target, explicitGoals, probe, profile, checkWarps = true)
        val effectiveTarget = if (allowRerouting && planned.goalNode != null) planned.goalNode.position else target
        val renderer = PathRenderer(planned.points, effectiveTarget, planned.hardBreaks) { isWater(client, it) }
        renderer.updateNearSegment(playerPos, { canBeSeen(client, it) }, { isWater(client, it) })
        active = ActiveNavigation(
            island = island,
            label = label,
            target = effectiveTarget,
            goalNode = planned.goalNode,
            allowRerouting = allowRerouting,
            routePoints = planned.points,
            hardBreaks = planned.hardBreaks,
            lastTightenPos = playerPos,
            lastProfile = profile,
            renderer = renderer,
        )
        closestNodeIdx = graph?.nearestIndex(playerPos) ?: -1
        val dist = renderer.remainingDistance.roundToInt()
        ClientFeedback.sendClickable("navigating to $label (${dist}m), click to stop", "/gsm nav stop")
        planned.warpSuggestion?.let { warp ->
            ClientFeedback.sendClickable("faster via ${warp.command} (${warp.remainingDistance.roundToInt()}m)", warp.command)
        }
    }

    private fun tick(client: Minecraft) {
        val state = GsmMod.skyBlock
        val player = client.player
        if (player == null || !state.inSkyBlock || state.island == SkyBlockIsland.UNKNOWN) return

        val island = state.island
        if (island != lastPreloadedIsland) {
            lastPreloadedIsland = island
            IslandGraphs.preload(island)
            NeuRepo.source.refreshIfDue()
        }

        val currentPending = pending
        if (currentPending != null) {
            val now = nowMs()
            if (now >= currentPending.expiresAt) {
                pending = null
            } else if (currentPending.island == island) {
                val graph = IslandGraphs.graph(island)
                if (graph != null || !IslandGraphs.hasGraph(island)) {
                    pending = null
                    val playerPos = playerBlockPos(player.x, player.eyeY, player.z)
                    when (currentPending) {
                        is PendingNavigation.Query -> applyMatch(
                            NavigationLogic.resolveQuery(currentPending.query, island, graph, playerPos, NeuRepo.index),
                            island, graph, playerPos,
                        )
                        is PendingNavigation.Target -> applyMatch(
                            NavigationLogic.resolveNpcTarget(currentPending.target, island, graph, playerPos, NeuRepo.index),
                            island, graph, playerPos,
                        )
                        is PendingNavigation.Coordinates -> startActive(
                            island, currentPending.label, currentPending.position,
                            explicitGoals = emptyList(), allowRerouting = false, graph = graph, playerPos = playerPos,
                        )
                    }
                }
            }
        }

        val current = active ?: return
        if (current.island != island) {
            active = null
            return
        }

        val playerPos = playerBlockPos(player.x, player.eyeY, player.z)

        if (playerPos.distanceSq(current.target) < NavigationLogic.TARGET_REACHED_DISTANCE_SQ) {
            val label = current.label
            active = null
            closestNodeIdx = -1
            ClientFeedback.sendClientMessage("reached $label", listOf(label))
            return
        }

        if (ticks++ % UPDATE_INTERVAL_TICKS != 0) return

        val profile = movementProfile(player)
        val profileChanged = profile.maxJumpBlocks != current.lastProfile.maxJumpBlocks ||
            profile.canClearFence != current.lastProfile.canClearFence
        val graph = IslandGraphs.graph(island)
        if (graph != null) {
            val newClosestIdx = graph.nearestIndex(playerPos)
            val nodeChanged = newClosestIdx >= 0 && newClosestIdx != closestNodeIdx
            if (nodeChanged || profileChanged) {
                val offPath = current.renderer.nearestPathDistanceSq(playerPos) > NavigationLogic.ON_PATH_MAX_DISTANCE_SQ
                if (newClosestIdx >= 0) closestNodeIdx = newClosestIdx
                var goalChanged = false
                val explicitGoals = if (current.allowRerouting) {
                    val candidates = graph.sameNpcNodes(current.label)
                    if (candidates.size > 1 && newClosestIdx >= 0) {
                        val better = IslandGraphPathfinder.shortestPathToAny(graph, graph.nodeAt(newClosestIdx), candidates)?.goal
                        if (better != null && better != current.goalNode) {
                            current.goalNode = better
                            goalChanged = true
                        }
                    }
                    candidates.ifEmpty { listOfNotNull(current.goalNode) }
                } else {
                    listOfNotNull(current.goalNode)
                }
                if (offPath || goalChanged || profileChanged) {
                    val nextTarget = if (goalChanged) current.goalNode?.position ?: current.target else current.target
                    current.target = nextTarget
                    val planned = RouteOptimizer.planRoute(graph, playerPos, nextTarget, explicitGoals, walkProbe(client), profile, checkWarps = false)
                    current.goalNode = planned.goalNode ?: current.goalNode
                    current.routePoints = planned.points
                    current.hardBreaks = planned.hardBreaks
                    current.lastTightenPos = playerPos
                    current.lastProfile = profile
                    current.renderer = PathRenderer(planned.points, nextTarget, planned.hardBreaks) { isWater(client, it) }
                }
            }
        } else if (profileChanged) {
            current.lastProfile = profile
            val planned = RouteOptimizer.planRoute(null, playerPos, current.target, emptyList(), walkProbe(client), profile, checkWarps = false)
            current.routePoints = planned.points
            current.hardBreaks = planned.hardBreaks
            current.lastTightenPos = playerPos
            current.renderer = PathRenderer(planned.points, current.target, planned.hardBreaks) { isWater(client, it) }
        }

        if (current.routePoints.size >= 3 && playerPos.distanceSq(current.lastTightenPos) > RE_TIGHTEN_MOVE_SQ) {
            current.lastTightenPos = playerPos
            val startWp = current.renderer.currentWaypointIndex()
            val (tightPts, tightBreaks) = RouteOptimizer.tightenHorizon(
                current.routePoints, current.hardBreaks, walkProbe(client), profile, startWp, TIGHTEN_WINDOW_NODES,
            )
            if (tightPts.size < current.routePoints.size) {
                current.routePoints = tightPts
                current.hardBreaks = tightBreaks
                current.renderer = PathRenderer(tightPts, current.target, tightBreaks) { isWater(client, it) }
            }
        }

        current.renderer.updateNearSegment(playerPos, { canBeSeen(client, it) }, { isWater(client, it) })
    }

    private fun render(event: WorldRenderEvent) {
        val current = active ?: return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val eye = player.getEyePosition(event.tickDelta)
        val look = player.getViewVector(event.tickDelta)
        val underwater = player.isEyeInFluid(FluidTags.WATER)
        current.renderer.render(
            context = event.context,
            eyeX = eye.x,
            eyeY = eye.y,
            eyeZ = eye.z,
            lookX = look.x,
            lookY = look.y,
            lookZ = look.z,
            playerEyeHeight = player.eyeHeight.toDouble(),
            colorArgb = ARGB.opaque(pathColor.value),
            label = if (showTargetLabel.value) current.label else null,
            startFromEye = startFromEye.value,
            isUnderwater = underwater,
            throughWalls = throughWalls.value,
            lineWidth = lineWidth.value.toFloat(),
        )
    }

    private fun onWorldChange() {
        val current = active
        active = null
        closestNodeIdx = -1
        lastPreloadedIsland = SkyBlockIsland.UNKNOWN
        if (current != null && pending == null) {
            ClientFeedback.sendClientMessage("navigation stopped on world switch")
        }
    }

    private fun clearAll() {
        active = null
        pending = null
        closestNodeIdx = -1
        lastPreloadedIsland = SkyBlockIsland.UNKNOWN
        ticks = 0
    }

    private fun movementProfile(player: LocalPlayer?): MovementProfile {
        if (player == null) return MovementProfile.DEFAULT
        val jumpStrength = player.getAttributeValue(Attributes.JUMP_STRENGTH)
        val jumpBoost = player.getEffect(MobEffects.JUMP_BOOST)?.amplifier
        return MovementProfile.fromJumpBoost(jumpStrength, jumpBoost)
    }

    private fun walkProbe(client: Minecraft): WalkProbe {
        val level = client.level ?: return NoOpWalkProbe
        val player = client.player ?: return NoOpWalkProbe
        return ClientLevelWalkProbe(level, player)
    }

    private fun playerBlockPos(x: Double, eyeY: Double, z: Double): GraphVec =
        GraphVec(floor(x), floor(eyeY), floor(z))

    private fun canBeSeen(client: Minecraft, point: GraphVec): Boolean {
        val level = client.level ?: return true
        val player = client.player ?: return true
        val eye = player.eyePosition
        val target = point.toVec3()
        if (eye.distanceToSqr(target) > MAX_VIEW_DISTANCE_SQ) return false
        val hit = level.clip(ClipContext(eye, target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
        return hit.type == HitResult.Type.MISS
    }

    private fun isWater(client: Minecraft, point: GraphVec): Boolean {
        val level = client.level ?: return false
        val blockPos = BlockPos.containing(point.x, point.y, point.z)
        if (!level.isLoaded(blockPos)) return false
        return level.getFluidState(blockPos).`is`(FluidTags.WATER)
    }

    private const val DEFAULT_COLOR = 0x55FFFF
    private const val UPDATE_INTERVAL_TICKS = 2
    private const val LOADING_TIMEOUT_MS = 15_000L
    private const val CROSS_ISLAND_TIMEOUT_MS = 120_000L
    private const val MAX_VIEW_DISTANCE_SQ = 150.0 * 150.0
    private const val RE_TIGHTEN_MOVE_SQ = 16.0 * 16.0
    private const val TIGHTEN_WINDOW_NODES = 12
    private const val LOW_FLOOR_TOP = 0.5625
    private const val FULL_TOP = 1.05
}
