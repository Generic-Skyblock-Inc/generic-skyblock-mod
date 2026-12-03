package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.RoomPuzzleLogic.BoulderStep
import dev.gsm.features.dungeons.RoomPuzzleLogic.Lever
import dev.gsm.features.dungeons.RoomPuzzleLogic.RoomPuzzle
import dev.gsm.features.dungeons.RoomPuzzleLogic.TeleportMaze
import dev.gsm.features.dungeons.RoomPuzzleLogic.WaterBoardRun
import dev.gsm.util.WorldRenderUtil
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.gizmos.TextGizmo
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object RoomPuzzles : Feature(
    "room_puzzles", "Dungeon Room Puzzles", "water board, teleport maze, boulder, ice fill and creeper beams",
    Category.DUNGEONS, islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val water = group("Water Board") { toggle("water_board", "Water Board Solver", true) }
    private val waterOptimized = group("Water Board") { toggle("water_optimized", "Optimized Solutions") }
    private val waterTracer = group("Water Board") { toggle("water_tracer", "Next Lever Tracer", true) }
    private val waterFirstColor = group("Water Board") { color("water_first_color", "Next Lever", 0x55FF55) }
    private val waterSecondColor = group("Water Board") { color("water_second_color", "Lever After", 0xFFAA00) }
    private val waterPath = group("Water Board") { toggle("water_path", "Water Path", true) }
    private val waterPreview = group("Water Board") { toggle("water_preview", "Path After Next Lever", true) }
    private val waterPathColor = group("Water Board") { color("water_path_color", "Water Path Color", 0x55AAFF) }
    private val maze = group("Teleport Maze") { toggle("tp_maze", "Teleport Maze Solver", true) }
    private val mazeTracer = group("Teleport Maze") { toggle("tp_maze_tracer", "Best Pad Tracer", true) }
    private val mazeFilled = group("Teleport Maze") { toggle("tp_maze_filled", "Filled Pads", true) }
    private val mazeOneColor = group("Teleport Maze") { color("tp_maze_one_color", "Only Pad", 0x55FF55) }
    private val mazeManyColor = group("Teleport Maze") { color("tp_maze_many_color", "Possible Pads", 0xFFAA00) }
    private val mazeVisitedColor = group("Teleport Maze") { color("tp_maze_visited_color", "Used Pads", 0xFF5555) }
    private val mazeTracerColor = group("Teleport Maze") { color("tp_maze_tracer_color", "Tracer", 0x55FFFF) }
    private val beams = group("Creeper Beams") { toggle("creeper_beams", "Creeper Beams Solver", true) }
    private val beamLines = group("Creeper Beams") { toggle("creeper_beams_lines", "Lines Between Pairs") }
    private val beamFilled = group("Creeper Beams") { toggle("creeper_beams_filled", "Filled Boxes", true) }
    private val boulder = group("Boulder") { toggle("boulder", "Boulder Solver", true) }
    private val boulderAll = group("Boulder") { toggle("boulder_all", "Show All Clicks") }
    private val boulderFilled = group("Boulder") { toggle("boulder_filled", "Filled Boxes") }
    private val boulderColor = group("Boulder") { color("boulder_color", "Click", 0x55FF55) }
    private val iceFill = group("Ice Fill") { toggle("ice_fill", "Ice Fill Solver", true) }
    private val iceFillOptimized = group("Ice Fill") { toggle("ice_fill_optimized", "Optimized Patterns") }
    private val iceFillColor = group("Ice Fill") { color("ice_fill_color", "Route", 0xFF55FF) }
    init {
        action("reset", "Reset Solvers") { clear() }
    }

    private const val IDENTIFY_INTERVAL = 20L
    private const val SCAN_INTERVAL = 5L
    private const val MAZE_PAD_HEIGHT = 0.8125
    private const val TRANSLUCENT = 0x80
    private const val PATH_WIDTH = 3f
    private const val DASH_LENGTH = 0.4
    private val beamColors = intArrayOf(0xFFAA00, 0x55FF55, 0xFF55FF, 0x00AAAA, 0xFFFF55, 0xAA0000, 0xFFFFFF, 0xAA00AA)

    private data class PuzzleRoom(val tile: RoomTile, val puzzle: RoomPuzzle, val frame: RoomFrame) {
        fun real(pos: RoomPos): BlockPos = frame.real(pos).let { BlockPos(it.x, it.y, it.z) }
    }

    private class WaterBoard(val room: PuzzleRoom, val run: WaterBoardRun, val levers: Map<Lever, BlockPos>) {
        val powered = mutableMapOf<Lever, Boolean>()
        var flow = emptyList<Segment>()
        var preview = emptyList<Segment>()
    }

    private data class Segment(val from: Vec3, val to: Vec3)

    private class Maze(val room: PuzzleRoom, val solver: TeleportMaze)
    private data class Beam(val first: BlockPos, val second: BlockPos, val color: Int)
    private class Boulder(val room: PuzzleRoom, val steps: MutableList<BoulderStep>)
    private class IceFill(val room: PuzzleRoom, val route: List<Vec3>)

    private var tick = 0L
    private var run = DungeonState.run
    private val rooms = mutableMapOf<RoomTile, PuzzleRoom?>()
    private var nextIdentifyAt = 0L
    private var currentTile: RoomTile? = null
    private var current: PuzzleRoom? = null
    private var waterBoard: WaterBoard? = null
    private var mazeRun: Maze? = null
    private var lastPosition: Vec3? = null
    private var lastBox: AABB? = null
    private var beamPairs = emptyList<Beam>()
    private var boulderRun: Boulder? = null
    private var iceFillRun: IceFill? = null

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (run != DungeonState.run) clear()
            if (!inPuzzleArea()) {
                if (currentTile != null) clear()
                return@listen
            }
            val player = event.client.player ?: return@listen
            val level = event.client.level ?: return@listen
            tick++
            track(level, player)
            lastPosition = player.position()
            lastBox = player.boundingBox
        }
        ClientTickEvents.START_CLIENT_TICK.register { client ->
            val player = client.player
            if (player != null && active() && maze.value) checkTeleport(player)
        }
        UseBlockCallback.EVENT.register { player, level, hand, hit ->
            if (level is ClientLevel && player is LocalPlayer && hand == InteractionHand.MAIN_HAND && active() && boulder.value) {
                if (currentTile == RoomTile.at(player.blockX, player.blockZ)) clickBoulder(hit.blockPos)
            }
            InteractionResult.PASS
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun active() = enabled && run == DungeonState.run &&
        GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS && inPuzzleArea()

    private fun inPuzzleArea() = !DungeonState.runFinished && DungeonState.progress?.bossEntered != true

    private fun clear() {
        run = DungeonState.run
        tick = 0
        rooms.clear()
        nextIdentifyAt = 0
        currentTile = null
        current = null
        waterBoard = null
        mazeRun = null
        lastPosition = null
        lastBox = null
        beamPairs = emptyList()
        boulderRun = null
        iceFillRun = null
    }

    private fun track(level: ClientLevel, player: LocalPlayer) {
        val tile = RoomTile.at(player.blockX, player.blockZ)
        if (tile != currentTile) {
            currentTile = tile
            current = null
            nextIdentifyAt = tick
            beamPairs = emptyList()
            lastPosition = null
            lastBox = null
        }
        if (current == null && tile !in rooms && tick >= nextIdentifyAt) {
            nextIdentifyAt = tick + IDENTIFY_INTERVAL
            identify(level, tile)
        }
        val room = rooms[tile]
        if (room != null && current == null) {
            current = room
            entered(level, room)
        }
        if (tick % SCAN_INTERVAL == 0L) scan(level)
        waterBoard?.let { pollLevers(level, it) }
    }

    private fun identify(level: ClientLevel, tile: RoomTile) {
        val centerX = tile.minX + 15
        val centerZ = tile.minZ + 15
        if (!level.hasChunk(centerX shr 4, centerZ shr 4)) return
        val core = RoomIdentity.roomCore { y -> blockId(level, BlockPos(centerX, y, centerZ)) }
        val roofY = core.highestY ?: return
        val puzzle = RoomPuzzleLogic.puzzleForCore(core.hash)
        if (puzzle == null) {
            rooms[tile] = null
            return
        }
        val frame = RoomIdentity.roomFrame(centerX, centerZ, roofY) {
            level.getBlockState(BlockPos(it.x, it.y, it.z)).`is`(Blocks.DYED_TERRACOTTA.blue())
        } ?: return
        rooms[tile] = PuzzleRoom(tile, puzzle, frame)
    }

    private fun entered(level: ClientLevel, room: PuzzleRoom) {
        when (room.puzzle) {
            RoomPuzzle.TELEPORT_MAZE -> if (mazeRun?.room != room) {
                mazeRun = Maze(room, TeleportMaze(RoomPuzzleLogic.mazePads.map(room.frame::real)))
            }
            else -> scan(level)
        }
    }

    private fun scan(level: ClientLevel) {
        val room = current ?: return
        when (room.puzzle) {
            RoomPuzzle.WATER_BOARD -> if (water.value) {
                if (waterBoard?.room != room) readWaterBoard(level, room)
                waterBoard?.takeIf { it.room == room }?.let { updateFlow(level, it) }
            }
            RoomPuzzle.CREEPER_BEAMS -> if (beams.value) {
                beamPairs = RoomPuzzleLogic.activeBeams { level.getBlockState(room.real(it)).`is`(Blocks.SEA_LANTERN) }.map {
                    Beam(room.real(it.first), room.real(it.second), beamColors[it.index % beamColors.size])
                }
            }
            RoomPuzzle.BOULDER -> if (boulder.value && boulderRun?.room != room) {
                val steps = RoomPuzzleLogic.boulderSteps(RoomPuzzleLogic.boulderLayout(relativeBlocks(level, room)))
                if (steps != null) boulderRun = Boulder(room, steps.toMutableList())
            }
            RoomPuzzle.ICE_FILL -> if (iceFill.value && iceFillRun?.room != room) {
                val route = RoomPuzzleLogic.iceFillRoute(iceFillOptimized.value, relativeBlocks(level, room))
                if (route.isNotEmpty()) iceFillRun = IceFill(room, route.map { Vec3.atBottomCenterOf(room.real(it)).add(0.0, 0.1, 0.0) })
            }
            else -> Unit
        }
    }

    private fun readWaterBoard(level: ClientLevel, room: PuzzleRoom) {
        val blocks = relativeBlocks(level, room)
        val wool = RoomPuzzleLogic.extendedWool(blocks) ?: return
        val pattern = RoomPuzzleLogic.waterPattern(blocks) ?: return
        val run = WaterBoardRun(RoomPuzzleLogic.waterSolution(waterOptimized.value, pattern, wool))
        if (!run.solved) return
        val board = WaterBoard(room, run, Lever.entries.associateWith { room.real(it.pos) })
        for ((lever, pos) in board.levers) leverPowered(level, pos)?.let { board.powered[lever] = it }
        waterBoard = board
    }

    private fun pollLevers(level: ClientLevel, board: WaterBoard) {
        for ((lever, pos) in board.levers) {
            val powered = leverPowered(level, pos) ?: continue
            val previous = board.powered.put(lever, powered)
            if (previous != null && previous != powered) {
                board.run.flipped(lever, tick)
                updateFlow(level, board)
            }
        }
    }

    private fun updateFlow(level: ClientLevel, board: WaterBoard) {
        if (!waterPath.value) {
            board.flow = emptyList()
            board.preview = emptyList()
            return
        }
        val grid = WaterBoardFlow.board(relativeBlocks(level, board.room))
        board.flow = grid.streams().map { segment(board.room, it) }
        val next = board.run.nextLevers().firstOrNull()?.let(WaterBoardFlow::block)
        board.preview = if (waterPreview.value && next != null) grid.streams(next).map { segment(board.room, it) } else emptyList()
    }

    private fun segment(room: PuzzleRoom, stream: WaterBoardFlow.Stream): Segment = Segment(
        Vec3.atCenterOf(room.real(RoomPos(stream.from.x, stream.from.y, WaterBoardFlow.FRONT_Z))),
        Vec3.atCenterOf(room.real(RoomPos(stream.to.x, stream.to.y, WaterBoardFlow.FRONT_Z))),
    )

    private fun leverPowered(level: ClientLevel, pos: BlockPos): Boolean? {
        val state = level.getBlockState(pos)
        return if (state.`is`(Blocks.LEVER)) state.getValue(BlockStateProperties.POWERED) else null
    }

    private fun checkTeleport(player: LocalPlayer) {
        val state = mazeRun ?: return
        if (current != state.room) return
        val previous = lastPosition ?: return
        val box = lastBox ?: return
        val position = player.position()
        if (position == previous) return
        state.solver.teleported(position, player.yRot, player.xRot, box)
    }

    private fun clickBoulder(pos: BlockPos) {
        val run = boulderRun?.takeIf { it.room == current } ?: return
        if (run.steps.firstOrNull()?.let { run.room.real(it.click) } == pos) run.steps.removeAt(0)
    }

    private fun relativeBlocks(level: ClientLevel, room: PuzzleRoom): (RoomPos) -> String =
        { blockId(level, room.real(it)) }

    private fun blockId(level: ClientLevel, pos: BlockPos): String =
        BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).block).toString()

    private fun render(event: WorldRenderEvent) {
        if (!active()) return
        val room = current ?: return
        val player = Minecraft.getInstance().player ?: return
        val eye = WorldRenderUtil.cameraPos(event.context).add(player.getViewVector(event.tickDelta))
        WorldRenderUtil.drawGizmos(event.context) {
            when (room.puzzle) {
                RoomPuzzle.WATER_BOARD -> if (water.value) waterBoard?.takeIf { it.room == room }?.let { renderWater(it, eye) }
                RoomPuzzle.TELEPORT_MAZE -> if (maze.value) mazeRun?.takeIf { it.room == room }?.let { renderMaze(it, eye) }
                RoomPuzzle.CREEPER_BEAMS -> if (beams.value) renderBeams()
                RoomPuzzle.BOULDER -> if (boulder.value) boulderRun?.takeIf { it.room == room }?.let { renderBoulder(it) }
                RoomPuzzle.ICE_FILL -> if (iceFill.value) iceFillRun?.takeIf { it.room == room }?.let {
                    WorldRenderUtil.emitPolyline(this, it.route, ARGB.opaque(iceFillColor.value))
                }
            }
        }
    }

    private fun GizmoPrimitives.renderWater(board: WaterBoard, eye: Vec3) {
        val pathColor = ARGB.opaque(waterPathColor.value)
        for (segment in board.flow) addLine(segment.from, segment.to, pathColor, PATH_WIDTH)
        val previewColor = ARGB.opaque(waterFirstColor.value)
        for (segment in board.preview) dashed(segment, previewColor)
        for (label in board.run.labels(tick)) {
            val pos = board.levers.getValue(label.lever)
            val tint = if (label.ready) 0xFF55FF55.toInt() else 0xFFFFFF55.toInt()
            addText(Vec3(pos.x + 0.5, pos.y + 1.5 + label.line * 0.5, pos.z + 0.5), label.text,
                TextGizmo.Style.forColorAndCentered(tint).withScale(1f))
        }
        if (!waterTracer.value) return
        val next = board.run.nextLevers()
        val first = next.firstOrNull()?.let(board.levers::getValue) ?: return
        WorldRenderUtil.emitPolyline(this, listOf(eye, Vec3.atCenterOf(first)), ARGB.opaque(waterFirstColor.value))
        val second = next.getOrNull(1)?.let(board.levers::getValue)
        if (second != null && second != first) {
            WorldRenderUtil.emitPolyline(this, listOf(Vec3.atCenterOf(first), Vec3.atCenterOf(second)), ARGB.opaque(waterSecondColor.value))
        }
    }

    private fun GizmoPrimitives.dashed(segment: Segment, color: Int) {
        val length = segment.from.distanceTo(segment.to)
        if (length <= 0.0) return
        val step = segment.to.subtract(segment.from).scale(1.0 / length)
        var start = 0.0
        while (start < length) {
            val end = minOf(start + DASH_LENGTH, length)
            addLine(segment.from.add(step.scale(start)), segment.from.add(step.scale(end)), color, PATH_WIDTH)
            start += DASH_LENGTH * 2
        }
    }

    private fun GizmoPrimitives.renderMaze(state: Maze, eye: Vec3) {
        val solver = state.solver
        for (pad in solver.pads) {
            val rgb = when (pad) {
                in solver.likely -> if (solver.likely.size == 1) mazeOneColor.value else mazeManyColor.value
                in solver.visited -> mazeVisitedColor.value
                else -> 0xFFFFFF
            }
            val box = AABB(pad.x.toDouble(), pad.y.toDouble(), pad.z.toDouble(), pad.x + 1.0, pad.y + MAZE_PAD_HEIGHT, pad.z + 1.0)
            WorldRenderUtil.emitBox(this, box, ARGB.opaque(rgb), if (mazeFilled.value) ARGB.color(TRANSLUCENT, rgb) else 0)
        }
        val best = solver.best ?: return
        if (mazeTracer.value) {
            WorldRenderUtil.emitPolyline(this, listOf(eye, Vec3(best.x + 0.5, best.y + 0.8, best.z + 0.5)), ARGB.opaque(mazeTracerColor.value))
        }
    }

    private fun GizmoPrimitives.renderBeams() {
        for (beam in beamPairs) {
            val stroke = ARGB.opaque(beam.color)
            val fill = if (beamFilled.value) ARGB.color(TRANSLUCENT, beam.color) else 0
            WorldRenderUtil.emitBlockBox(this, beam.first.x, beam.first.y, beam.first.z, stroke, fill)
            WorldRenderUtil.emitBlockBox(this, beam.second.x, beam.second.y, beam.second.z, stroke, fill)
            if (beamLines.value) WorldRenderUtil.emitPolyline(this, listOf(Vec3.atCenterOf(beam.first), Vec3.atCenterOf(beam.second)), stroke)
        }
    }

    private fun GizmoPrimitives.renderBoulder(run: Boulder) {
        val tint = ARGB.opaque(boulderColor.value)
        val fill = if (boulderFilled.value) ARGB.color(TRANSLUCENT, boulderColor.value) else 0
        val steps = if (boulderAll.value) run.steps else run.steps.take(1)
        for (step in steps) {
            val pos = run.room.real(step.box)
            WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, tint, fill)
        }
    }
}
