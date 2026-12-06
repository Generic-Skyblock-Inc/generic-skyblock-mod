package dev.gsm.features.dungeons

import dev.gsm.core.event.BlockInteractEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.EntityRenderCheck
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.features.dungeons.DungeonPuzzles.blaze
import dev.gsm.features.dungeons.DungeonPuzzles.blazeCount
import dev.gsm.features.dungeons.DungeonPuzzles.blazeDoneParty
import dev.gsm.features.dungeons.DungeonPuzzles.blazeLabel
import dev.gsm.features.dungeons.DungeonPuzzles.blazeLine
import dev.gsm.features.dungeons.DungeonPuzzles.blazeOrder
import dev.gsm.features.dungeons.DungeonPuzzles.hideBlazesAfterSolve
import dev.gsm.features.dungeons.DungeonPuzzles.icePath
import dev.gsm.features.dungeons.DungeonPuzzles.icePathColor
import dev.gsm.features.dungeons.DungeonPuzzles.invertBlaze
import dev.gsm.features.dungeons.DungeonPuzzles.laterBlazeColor
import dev.gsm.features.dungeons.DungeonPuzzles.nextBlazeColor
import dev.gsm.features.dungeons.DungeonPuzzles.secondBlazeColor
import dev.gsm.features.dungeons.DungeonPuzzles.ticTacToe
import dev.gsm.features.dungeons.DungeonPuzzles.ticTacToeBlockWrong
import dev.gsm.features.dungeons.DungeonPuzzles.ticTacToeColor
import dev.gsm.features.dungeons.WorldPuzzleLogic.BlazeOrder
import dev.gsm.features.dungeons.WorldPuzzleLogic.IceCell
import dev.gsm.features.dungeons.run.IdentifiedRoomTracker
import dev.gsm.features.dungeons.run.LevelRoomIdentifier
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.gizmos.TextGizmo
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.monster.Silverfish
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.properties.AttachFace
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.roundToInt

internal object WorldPuzzles {
    private const val ROOM_IDENTIFY_RETRY_TICKS = 20L
    private const val ICE_PATH_ROOF_Y = 100
    private const val ICE_PATH_Y = 67
    private val roomDirections = listOf(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)

    private data class Tile(val x: Int, val z: Int) {
        val centerX get() = x * 32 - 185
        val centerZ get() = z * 32 - 185

        fun bounds(level: ClientLevel) = AABB(
            centerX - 15.0, level.minY.toDouble(), centerZ - 15.0,
            centerX + 17.0, level.maxY + 1.0, centerZ + 17.0,
        )

        companion object {
            fun at(pos: BlockPos) = Tile(Math.floorDiv(pos.x + 200, 32), Math.floorDiv(pos.z + 200, 32))
        }
    }

    private data class BlazeTag(val stand: ArmorStand, val maxHealth: Long)
    private class BlazeTargets(val boxes: List<AABB>) {
        val labelPosition: Vec3
        val tracer: List<Vec3>

        init {
            val first = boxes.first()
            val center = first.center
            labelPosition = Vec3(center.x, first.maxY + 0.2, center.z)
            tracer = boxes.getOrNull(1)?.let { listOf(center, it.center) }.orEmpty()
        }
    }
    private data class Board(val cells: List<BlockPos>, val marks: String)
    private data class IceMaze(val room: IceRoom, val arena: WorldPuzzleLogic.IceArena, val readAt: Long)

    private class IceRoom(val tile: Tile, private val exit: Direction) {
        private val right = exit.counterClockWise
        private val anchor = roomMarker(tile, ICE_PATH_Y, exit)

        fun toWorld(cell: IceCell): BlockPos =
            anchor.offset(right.stepX * cell.x + exit.stepX * cell.z, 0, right.stepZ * cell.x + exit.stepZ * cell.z)

        fun toLocal(pos: BlockPos): IceCell {
            val dx = pos.x - anchor.x
            val dz = pos.z - anchor.z
            return IceCell(dx * right.stepX + dz * right.stepZ, dx * exit.stepX + dz * exit.stepZ)
        }
    }

    private var tick = 0L
    private var run = DungeonState.run
    private var currentTile: Tile? = null
    private val rooms = IdentifiedRoomTracker(ROOM_IDENTIFY_RETRY_TICKS)
    private var blazeTargets: BlazeTargets? = null
    private var board: Board? = null
    private var buttonBoxes = emptyList<BlockPos>()
    private var ticTacToeSolution = emptyList<Int>()
    private val blazeCompletion = WorldPuzzleLogic.BlazeCompletion<Tile>()
    private var solvedBlazeTile: Tile? = null
    private var iceMaze: IceMaze? = null
    private var iceStart: IceCell? = null
    private var iceRoute = emptyList<Vec3>()

    fun onTick(event: ClientTickEvent) {
        if (run != DungeonState.run) {
            rooms.clear()
            clear()
        }
        if (!inPuzzleArea()) {
            if (currentTile != null) clear()
            return
        }
        val player = event.client.player ?: return
        val level = event.client.level ?: return
        val position = player.position()
        val tile = Tile.at(player.blockPosition())
        if (currentTile != tile) {
            clear()
            currentTile = tile
        }
        tick++
        if (blaze.value && tick % 3 == 0L) scanBlazes(level, position)
        if (ticTacToe.value && tick % 4 == 0L) scanBoard(level, position)
        if (icePath.value && tick % 5 == 0L) scanIcePath(level, position)
    }

    private fun inPuzzleArea() = !DungeonState.runFinished && DungeonState.progress?.bossEntered != true

    fun clear() {
        run = DungeonState.run
        currentTile = null
        tick = 0
        blazeTargets = null
        board = null
        buttonBoxes = emptyList()
        ticTacToeSolution = emptyList()
        blazeCompletion.clear()
        solvedBlazeTile = null
        clearIcePath()
    }

    fun onEntityRender(check: EntityRenderCheck) {
        if (!hideBlazesAfterSolve.value || !inPuzzleArea() || run != DungeonState.run) return
        val entity = check.entity
        if (entity is Blaze) {
            if (entity.health <= 0f || Tile.at(entity.blockPosition()) == solvedBlazeTile) check.hide()
            return
        }
        if (entity is ArmorStand && entity.hasCustomName() && Tile.at(entity.blockPosition()) == solvedBlazeTile) {
            if (WorldPuzzleLogic.parseBlazeMaxHealth(entity.name.string) != null) check.hide()
        }
    }

    fun onBlockInteract(event: BlockInteractEvent) {
        if (event.hand != InteractionHand.MAIN_HAND || !ticTacToe.value || !ticTacToeBlockWrong.value) return
        if (event.player.isShiftKeyDown || !inPuzzleArea() || run != DungeonState.run) return
        val currentBoard = board ?: return
        if (buttonBoxes.isEmpty()) return
        val pos = event.hit.blockPos
        if (pos in currentBoard.cells && pos !in buttonBoxes) {
            event.cancel()
            ClientFeedback.sendActionbar("blocked wrong tic tac toe button (sneak to bypass)")
        }
    }

    private fun scanBlazes(level: ClientLevel, origin: Vec3) {
        val tile = currentTile ?: return
        rooms.update(RoomTile(tile.x, tile.z), tick) { LevelRoomIdentifier.identify(level, it) }
        val detected = rooms.current?.let { WorldPuzzleLogic.blazeOrder(it.name) }
        val blazes = if (detected == null) emptyList() else level.getEntitiesOfClass(ArmorStand::class.java, tile.bounds(level)) {
            it.isAlive && it.hasCustomName() && Tile.at(it.blockPosition()) == tile
        }.mapNotNull { stand -> WorldPuzzleLogic.parseBlazeMaxHealth(stand.name.string)?.let { BlazeTag(stand, it) } }
        val blazeRoom = tile.takeIf { blazes.isNotEmpty() }
        if (blazeCompletion.observe(blazeRoom, blazes.size, Tile.at(BlockPos.containing(origin)))) {
            solvedBlazeTile = tile
            if (blazeDoneParty.value) ClientFeedback.sendPartyChat("blaze done")
        }
        if (detected == null || blazes.isEmpty()) {
            blazeTargets = null
            return
        }
        val order = when (blazeOrder.value) {
            "Higher" -> BlazeOrder.HIGHER
            "Lower" -> BlazeOrder.LOWER
            else -> detected
        }
        val sorted = WorldPuzzleLogic.sortBlazes(blazes, if (invertBlaze.value) opposite(order) else order, BlazeTag::maxHealth)
        val seenBlazeIds = HashSet<Int>()
        val boxes = sorted.asSequence().mapNotNull { tag ->
            val stand = tag.stand
            val entity = level.getEntity(stand.id - 1) as? Blaze
            if (entity != null && entity.position().distanceToSqr(stand.position()) <= 16.0) {
                if (!entity.isAlive || !seenBlazeIds.add(entity.id)) return@mapNotNull null
                entity.boundingBox.inflate(0.1)
            } else {
                AABB.ofSize(stand.position().add(0.0, -0.7, 0.0), 0.9, 1.9, 0.9)
            }
        }.take(blazeCount.value.roundToInt()).toList()
        blazeTargets = if (boxes.isEmpty()) null else BlazeTargets(boxes)
    }

    private fun opposite(order: BlazeOrder) = when (order) {
        BlazeOrder.HIGHER -> BlazeOrder.LOWER
        BlazeOrder.LOWER -> BlazeOrder.HIGHER
    }

    private fun scanBoard(level: ClientLevel, origin: Vec3) {
        val frames = level.getEntitiesOfClass(ItemFrame::class.java, scanArea(origin, 20.0)) {
            Tile.at(it.blockPosition()) == currentTile && it.direction.axis.isHorizontal && it.item.`is`(Items.FILLED_MAP) &&
                it.position().distanceToSqr(origin) <= 20.0 * 20.0
        }
        val framesByPos = frames.associateBy { it.blockPosition() }
        val discovered = frames.sortedBy { it.position().distanceToSqr(origin) }
            .firstNotNullOfOrNull { findBoard(level, it, framesByPos) }
        if (discovered == board) return
        board = discovered
        ticTacToeSolution = if (discovered != null &&
            discovered.marks.count { it == WorldPuzzleLogic.X } == discovered.marks.count { it == WorldPuzzleLogic.O } + 1
        ) {
            WorldPuzzleLogic.solveTicTacToe(discovered.marks.toCharArray())
        } else {
            emptyList()
        }
        buttonBoxes = discovered?.let { ticTacToeSolution.map(it.cells::get) }.orEmpty()
    }

    private fun findBoard(level: ClientLevel, anchor: ItemFrame, frames: Map<BlockPos, ItemFrame>): Board? {
        val direction = anchor.direction
        val right = direction.counterClockWise
        val at = anchor.blockPosition()
        for (row in 0..2) for (column in 0..2) {
            val topLeft = at.above(row).relative(right, -column)
            val cells = List(9) { topLeft.below(it / 3).relative(right, it % 3) }
            val marks = CharArray(9)
            var valid = true
            for ((index, pos) in cells.withIndex()) {
                val frame = frames[pos]
                val mark = if (frame == null) {
                    val state = level.getBlockState(pos)
                    WorldPuzzleLogic.EMPTY.takeIf {
                        state.`is`(Blocks.STONE_BUTTON) && state.getValue(BlockStateProperties.ATTACH_FACE) == AttachFace.WALL &&
                            state.getValue(BlockStateProperties.HORIZONTAL_FACING) == direction
                    }
                } else {
                    val map = frame.item.get(DataComponents.MAP_ID)?.let(level::getMapData)
                    map?.colors?.getOrNull(8256)?.let(WorldPuzzleLogic::ticTacToeMark)?.takeIf { frame.direction == direction }
                }
                if (mark == null) {
                    valid = false
                    break
                }
                marks[index] = mark
            }
            if (valid) return Board(cells, marks.concatToString())
        }
        return null
    }

    private fun scanIcePath(level: ClientLevel, origin: Vec3) {
        val fish = level.getEntitiesOfClass(Silverfish::class.java, scanArea(origin, 24.0)) {
            Tile.at(it.blockPosition()) == currentTile && it.isAlive && it.blockY == ICE_PATH_Y && it.position().distanceToSqr(origin) <= 24.0 * 24.0 &&
                level.getBlockState(it.blockPosition().below()).`is`(Blocks.PACKED_ICE)
        }.minByOrNull { it.position().distanceToSqr(origin) }
        if (fish == null) {
            clearIcePath()
            return
        }

        val position = fish.blockPosition()
        val tile = Tile.at(position)
        val maze = iceMaze?.takeIf { it.room.tile == tile && tick - it.readAt < 40 } ?: readIceMaze(level, tile)
        if (maze == null) {
            clearIcePath()
            return
        }
        val movedX = fish.x - fish.xo
        val movedZ = fish.z - fish.zo
        if (movedX * movedX + movedZ * movedZ >= 0.0001) {
            iceMaze = maze
            iceStart = null
            iceRoute = emptyList()
            return
        }
        val start = maze.room.toLocal(position)
        if (maze === iceMaze && start == iceStart) return
        iceMaze = maze
        iceStart = start
        iceRoute = WorldPuzzleLogic.solveIcePath(maze.arena.grid, start, maze.arena.exit).map {
            val pos = maze.room.toWorld(it)
            Vec3(pos.x + 0.5, pos.y + 0.15, pos.z + 0.5)
        }
    }

    private fun readIceMaze(level: ClientLevel, tile: Tile): IceMaze? {
        val exit = roomExit(level, tile, ICE_PATH_ROOF_Y) ?: return null
        val room = IceRoom(tile, exit)
        val arena = WorldPuzzleLogic.readIceArena { level.getBlockState(room.toWorld(it)).isAir }
        return IceMaze(room, arena, tick)
    }

    private fun clearIcePath() {
        iceMaze = null
        iceStart = null
        iceRoute = emptyList()
    }

    private fun roomExit(level: ClientLevel, tile: Tile, y: Int): Direction? =
        roomDirections.firstOrNull { level.getBlockState(roomMarker(tile, y, it)).`is`(Blocks.DYED_TERRACOTTA.blue()) }

    private fun roomMarker(tile: Tile, y: Int, exit: Direction): BlockPos =
        BlockPos(tile.centerX, y, tile.centerZ)
            .relative(exit.opposite, 15).relative(exit.counterClockWise.opposite, 15)

    private fun scanArea(center: Vec3, radius: Double) = AABB.ofSize(center, radius * 2, radius * 2, radius * 2)

    fun render(event: WorldRenderEvent) {
        if (!inPuzzleArea() || run != DungeonState.run) return
        val targets = blazeTargets.takeIf { blaze.value }
        val buttons = buttonBoxes.takeIf { ticTacToe.value }.orEmpty()
        val route = iceRoute.takeIf { icePath.value }.orEmpty()
        if (targets == null && buttons.isEmpty() && route.size < 2) return
        WorldRenderUtil.drawGizmos(event.context) {
            if (targets != null) {
                for ((index, box) in targets.boxes.withIndex()) {
                    val tint = ARGB.opaque(when (index) {
                        0 -> nextBlazeColor.value
                        1 -> secondBlazeColor.value
                        else -> laterBlazeColor.value
                    })
                    WorldRenderUtil.emitBox(this, box, tint)
                }
                if (blazeLabel.value) {
                    val style = TextGizmo.Style.forColorAndCentered(ARGB.opaque(nextBlazeColor.value)).withScale(1f)
                    addText(targets.labelPosition, "next", style)
                }
                if (blazeLine.value && targets.tracer.isNotEmpty()) {
                    WorldRenderUtil.emitPolyline(this, targets.tracer, ARGB.opaque(secondBlazeColor.value))
                }
            }
            if (buttons.isNotEmpty()) {
                val tint = ARGB.opaque(ticTacToeColor.value)
                for (pos in buttons) WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, tint)
            }
            if (route.size >= 2) {
                val tint = ARGB.opaque(icePathColor.value)
                WorldRenderUtil.emitPolyline(this, route, tint)
            }
        }
    }
}
