package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.WorldPuzzleLogic.BlazeOrder
import dev.gsm.features.dungeons.WorldPuzzleLogic.IceCell
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.gizmos.TextGizmo
import net.minecraft.util.ARGB
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.monster.Blaze
import net.minecraft.world.entity.monster.Silverfish
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.ChestBlockEntity
import net.minecraft.world.level.block.state.properties.AttachFace
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.roundToInt

@GsmFeature
internal object WorldPuzzles : Feature(
    "world_puzzles", "Dungeon World Puzzles", "blaze, tic tac toe and ice path solvers", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val blaze = group("Blaze") { toggle("blaze", "Blaze Solver", true) }
    private val blazeOrder = group("Blaze") {
        dropdown("blaze_order", "Blaze Order", listOf("Auto", "Higher", "Lower"), "Auto")
    }
    private val invertBlaze = group("Blaze") { toggle("blaze_invert", "Invert Order") }
    private val blazeCount = group("Blaze") { slider("blaze_count", "Blazes Shown", 2.0, 1.0..10.0) }
    private val blazeLine = group("Blaze") { toggle("blaze_line", "Line to Second Blaze", true) }
    private val blazeLabel = group("Blaze") { toggle("blaze_label", "Next Label", true) }
    private val blazeDoneParty = group("Blaze") { toggle("blaze_done_party", "Say Blaze Done in Party Chat") }
    private val ticTacToe = group("Tic Tac Toe") { toggle("tic_tac_toe", "Tic Tac Toe Solver", true) }
    private val icePath = group("Ice Path") { toggle("ice_path", "Ice Path Solver", true) }
    private val nextColor = group("Colors") { color("next_color", "Next Blaze", 0x55FF55) }
    private val secondColor = group("Colors") { color("second_color", "Second Blaze and Line", 0xFFFF55) }
    private val otherColor = group("Colors") { color("other_color", "Later Blazes", 0xFFFFFF) }
    private val buttonColor = group("Colors") { color("button_color", "Tic Tac Toe Move", 0x55FF55) }
    private val iceColor = group("Colors") { color("ice_color", "Ice Path Route", 0x55FFFF) }
    private const val LOWER_BLAZE_ROOF_Y = 83
    private const val HIGHER_BLAZE_ROOF_Y = 133
    private const val ICE_PATH_ROOF_Y = 100
    private const val ICE_PATH_Y = 67
    private val roomDirections = listOf(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)

    private data class Tile(val x: Int, val z: Int) {
        val centerX get() = x * 32 - 185
        val centerZ get() = z * 32 - 185

        companion object {
            fun at(pos: BlockPos) = Tile(Math.floorDiv(pos.x + 200, 32), Math.floorDiv(pos.z + 200, 32))
        }
    }

    private data class BlazeTag(val stand: ArmorStand, val maxHealth: Long)
    private data class BlazeRoom(val tile: Tile, val order: BlazeOrder?)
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
    private var blazeRoom: BlazeRoom? = null
    private var blazeTargets: BlazeTargets? = null
    private var board: Board? = null
    private var buttonBoxes = emptyList<BlockPos>()
    private var ticTacToeSolution = emptyList<Int>()
    private val blazeCompletion = WorldPuzzleLogic.BlazeCompletion<Tile>()
    private var iceMaze: IceMaze? = null
    private var iceStart: IceCell? = null
    private var iceRoute = emptyList<Vec3>()

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (run != DungeonState.run) clear()
            if (!inPuzzleArea()) {
                if (currentTile != null) clear()
                return@listen
            }
            val player = event.client.player ?: return@listen
            val level = event.client.level ?: return@listen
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
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun inPuzzleArea() = !DungeonState.runFinished && DungeonState.progress?.bossEntered != true

    private fun clear() {
        run = DungeonState.run
        currentTile = null
        tick = 0
        blazeRoom = null
        blazeTargets = null
        board = null
        buttonBoxes = emptyList()
        ticTacToeSolution = emptyList()
        blazeCompletion.clear()
        clearIcePath()
    }

    private fun scanBlazes(level: ClientLevel, origin: Vec3) {
        val tags = level.getEntitiesOfClass(ArmorStand::class.java, scanArea(origin, 35.0)) {
            it.isAlive && it.hasCustomName() && it.position().distanceToSqr(origin) <= 35.0 * 35.0
        }.mapNotNull { stand ->
            val hp = WorldPuzzleLogic.parseBlazeMaxHealth(stand.name.string) ?: return@mapNotNull null
            BlazeTag(stand, hp)
        }.filter { Tile.at(it.stand.blockPosition()) == currentTile }.groupBy { Tile.at(it.stand.blockPosition()) }
        val room = tags.entries
            .filter { (tile, group) ->
                tile == blazeRoom?.tile || isBlazeColumn(group) || blazeOrderFromRoof(level, tile) != null
            }
            .minByOrNull { (_, group) -> group.minOf { it.stand.position().distanceToSqr(origin) } }
        if (blazeCompletion.observe(room?.key, room?.value?.size ?: 0, Tile.at(BlockPos.containing(origin))) && blazeDoneParty.value) {
            ClientFeedback.sendPartyChat("blaze done")
        }
        if (room == null) {
            blazeRoom = null
            blazeTargets = null
            return
        }

        val (tile, blazes) = room
        val knownOrder = blazeRoom?.takeIf { it.tile == tile }?.order
        val detected = knownOrder ?: blazeOrderFromRoof(level, tile) ?: detectBlazeOrder(level, tile, blazes)
        blazeRoom = BlazeRoom(tile, detected)
        val order = when (blazeOrder.value) {
            "Higher" -> BlazeOrder.HIGHER
            "Lower" -> BlazeOrder.LOWER
            else -> detected
        }
        if (order == null || blazes.map(BlazeTag::maxHealth).toSet().size != blazes.size) {
            blazeTargets = null
            return
        }
        val sorted = WorldPuzzleLogic.sortBlazes(blazes, if (invertBlaze.value) opposite(order) else order, BlazeTag::maxHealth)
        val boxes = sorted.asSequence().mapNotNull { tag ->
            val stand = tag.stand
            val entity = level.getEntity(stand.id - 1) as? Blaze
            if (entity != null && entity.position().distanceToSqr(stand.position()) <= 16.0) {
                entity.boundingBox.inflate(0.1).takeIf { entity.isAlive }
            } else {
                AABB.ofSize(stand.position().add(0.0, -0.7, 0.0), 0.9, 1.9, 0.9)
            }
        }.take(blazeCount.value.roundToInt()).toList()
        blazeTargets = if (boxes.isEmpty()) null else BlazeTargets(boxes)
    }

    private fun isBlazeColumn(blazes: List<BlazeTag>): Boolean =
        blazes.size in 2..10 &&
            blazes.maxOf { it.stand.y } - blazes.minOf { it.stand.y } >= 4.0 &&
            blazes.maxOf { it.stand.x } - blazes.minOf { it.stand.x } <= 4.0 &&
            blazes.maxOf { it.stand.z } - blazes.minOf { it.stand.z } <= 4.0

    private fun blazeOrderFromRoof(level: ClientLevel, tile: Tile): BlazeOrder? = when {
        roomExit(level, tile, LOWER_BLAZE_ROOF_Y) != null -> BlazeOrder.LOWER
        roomExit(level, tile, HIGHER_BLAZE_ROOF_Y) != null -> BlazeOrder.HIGHER
        else -> null
    }

    private fun detectBlazeOrder(level: ClientLevel, tile: Tile, blazes: List<BlazeTag>): BlazeOrder? {
        val x = blazes.map { it.stand.x }.average()
        val z = blazes.map { it.stand.z }.average()
        val lowest = blazes.minOf { it.stand.y } - 1.0
        val highest = blazes.maxOf { it.stand.y } - 1.0
        val chest = chests(level, tile)
            .map { it to (it.x + 0.5 - x) * (it.x + 0.5 - x) + (it.z + 0.5 - z) * (it.z + 0.5 - z) }
            .filter { (pos, distance) -> distance <= 36.0 && (pos.y < lowest - 1.0 || pos.y > highest + 1.0) }
            .minByOrNull { (_, distance) -> distance }?.first
            ?: return null
        return WorldPuzzleLogic.detectBlazeOrder(chest.y.toDouble(), lowest, highest)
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

    private fun chests(level: ClientLevel, tile: Tile): List<BlockPos> = buildList {
        val x = tile.centerX
        val z = tile.centerZ
        for (cx in ((x - 15) shr 4)..((x + 16) shr 4)) for (cz in ((z - 15) shr 4)..((z + 16) shr 4)) {
            val chunk = level.chunkSource.getChunk(cx, cz, ChunkStatus.FULL, false) ?: continue
            for ((pos, entity) in chunk.blockEntities) {
                if (entity is ChestBlockEntity && Tile.at(pos) == tile) add(pos)
            }
        }
    }

    private fun scanArea(center: Vec3, radius: Double) = AABB.ofSize(center, radius * 2, radius * 2, radius * 2)

    private fun render(event: WorldRenderEvent) {
        if (!inPuzzleArea() || run != DungeonState.run) return
        val targets = blazeTargets.takeIf { blaze.value }
        val buttons = buttonBoxes.takeIf { ticTacToe.value }.orEmpty()
        val route = iceRoute.takeIf { icePath.value }.orEmpty()
        if (targets == null && buttons.isEmpty() && route.size < 2) return
        WorldRenderUtil.drawGizmos(event.context) {
            if (targets != null) {
                for ((index, box) in targets.boxes.withIndex()) {
                    val tint = ARGB.opaque(when (index) {
                        0 -> nextColor.value
                        1 -> secondColor.value
                        else -> otherColor.value
                    })
                    WorldRenderUtil.emitBox(this, box, tint)
                }
                if (blazeLabel.value) {
                    addText(targets.labelPosition, "next", TextGizmo.Style.forColorAndCentered(ARGB.opaque(nextColor.value)).withScale(1f))
                }
                if (blazeLine.value && targets.tracer.isNotEmpty()) {
                    WorldRenderUtil.emitPolyline(this, targets.tracer, ARGB.opaque(secondColor.value))
                }
            }
            if (buttons.isNotEmpty()) {
                val tint = ARGB.opaque(buttonColor.value)
                for (pos in buttons) WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, tint)
            }
            if (route.size >= 2) {
                val tint = ARGB.opaque(iceColor.value)
                WorldRenderUtil.emitPolyline(this, route, tint)
            }
        }
    }
}
