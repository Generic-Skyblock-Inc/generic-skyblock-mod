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
import net.minecraft.tags.FluidTags
import net.minecraft.util.ARGB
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
        val probe: WalkProbe,
        var profile: MovementProfile,
        var guide: WalkGuide,
        var renderer: PathRenderer,
    )

    private sealed interface PendingNavigation {
        val island: SkyBlockIsland
        val expiresAt: Long

        data class Query(override val island: SkyBlockIsland, val query: String, override val expiresAt: Long) : PendingNavigation
        data class Target(override val island: SkyBlockIsland, val target: NavTarget, override val expiresAt: Long) : PendingNavigation
        data class Coordinates(override val island: SkyBlockIsland, val label: String, val position: GraphVec, override val expiresAt: Long) : PendingNavigation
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
        val probe = client.level?.let(::LevelWalkProbe) ?: NoOpWalkProbe
        val profile = client.player?.let(::movementProfile) ?: MovementProfile.DEFAULT
        val planned = RouteOptimizer.planRoute(graph, playerPos, target, explicitGoals, probe, profile, checkWarps = true)
        val effectiveTarget = if (allowRerouting && planned.goalNode != null) planned.goalNode.position else target
        val guide = WalkGuide(probe, profile, playerPos, planned.stops, planned.breaks, active?.guide?.trail)
        active = ActiveNavigation(
            island = island,
            label = label,
            target = effectiveTarget,
            goalNode = planned.goalNode,
            allowRerouting = allowRerouting,
            probe = probe,
            profile = profile,
            guide = guide,
            renderer = PathRenderer(guide.trail, effectiveTarget),
        )
        closestNodeIdx = graph?.nearestIndex(playerPos) ?: -1
        val dist = guide.trail.remaining.roundToInt()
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
        val profileChanged = profile.maxJumpBlocks != current.profile.maxJumpBlocks || profile.canClearFence != current.profile.canClearFence
        val graph = IslandGraphs.graph(island)
        val closest = graph?.nearestIndex(playerPos) ?: -1
        val nodeChanged = closest >= 0 && closest != closestNodeIdx
        if (nodeChanged) closestNodeIdx = closest
        if (nodeChanged || profileChanged) {
            val goalChanged = graph != null && current.allowRerouting && switchGoal(current, graph, closest)
            if (goalChanged || profileChanged || current.guide.rejoined || current.guide.trail.strayed > REPLAN_DISTANCE) {
                replan(current, graph, playerPos, profile, keepShorter = !goalChanged && !profileChanged)
            }
        }
        current.guide.update(player.position().toGraphVec(), player.hasFooting)
        current.renderer.findWaterSurfaces(player.eyePosition.toGraphVec(), current.probe)
    }

    private fun switchGoal(current: ActiveNavigation, graph: IslandGraph, closest: Int): Boolean {
        val candidates = graph.sameNpcNodes(current.label)
        if (candidates.size < 2 || closest < 0) return false
        val better = IslandGraphPathfinder.shortestPathToAny(graph, graph.nodeAt(closest), candidates)?.goal ?: return false
        if (better == current.goalNode) return false
        current.goalNode = better
        current.target = better.position
        return true
    }

    private fun replan(current: ActiveNavigation, graph: IslandGraph?, playerPos: GraphVec, profile: MovementProfile, keepShorter: Boolean) {
        val goals = if (graph != null && current.allowRerouting) graph.sameNpcNodes(current.label) else emptyList()
        val planned = RouteOptimizer.planRoute(
            graph, playerPos, current.target, goals.ifEmpty { listOfNotNull(current.goalNode) }, current.probe, profile, checkWarps = false,
        )
        if (keepShorter && planned.estimatedDistance > current.guide.trail.remaining - WORTH_SWITCHING) return
        current.goalNode = planned.goalNode ?: current.goalNode
        current.profile = profile
        current.guide = WalkGuide(current.probe, profile, playerPos, planned.stops, planned.breaks, current.guide.trail)
        current.renderer = PathRenderer(current.guide.trail, current.target)
    }

    private fun render(event: WorldRenderEvent) {
        val current = active ?: return
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val eye = player.getEyePosition(event.tickDelta).toGraphVec()
        val look = player.getViewVector(event.tickDelta).toGraphVec()
        val feet = player.getPosition(event.tickDelta).toGraphVec()
        current.renderer.follow(feet, eye, look, startFromEye.value, current.probe, System.nanoTime())
        current.renderer.render(
            context = event.context,
            eye = eye,
            colorArgb = ARGB.opaque(pathColor.value),
            label = if (showTargetLabel.value) current.label else null,
            startFromEye = startFromEye.value,
            underwater = player.isEyeInFluid(FluidTags.WATER),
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

    private fun playerBlockPos(x: Double, eyeY: Double, z: Double): GraphVec =
        GraphVec(floor(x), floor(eyeY), floor(z))

    private const val DEFAULT_COLOR = 0x55FFFF
    private const val UPDATE_INTERVAL_TICKS = 2
    private const val LOADING_TIMEOUT_MS = 15_000L
    private const val CROSS_ISLAND_TIMEOUT_MS = 120_000L
    private const val REPLAN_DISTANCE = 7.0
    private const val WORTH_SWITCHING = 4.0
}
