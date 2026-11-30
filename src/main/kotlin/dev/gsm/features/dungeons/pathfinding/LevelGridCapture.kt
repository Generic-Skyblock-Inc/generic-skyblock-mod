package dev.gsm.features.dungeons.pathfinding

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.tags.BlockTags
import net.minecraft.tags.FluidTags
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.status.ChunkStatus
import java.util.IdentityHashMap
import kotlin.math.max
import kotlin.math.min

internal object BlockKinds {
    private const val LOW_FLOOR_TOP = 0.5
    private const val FULL_TOP = 1.0
    private val hazardBlocks = setOf(
        Blocks.MAGMA_BLOCK, Blocks.CACTUS, Blocks.COBWEB, Blocks.SWEET_BERRY_BUSH, Blocks.POWDER_SNOW, Blocks.WITHER_ROSE,
    )
    private val cache = IdentityHashMap<BlockState, BlockKind>()

    fun of(state: BlockState): BlockKind = cache.getOrPut(state) { classify(state) }

    private fun classify(state: BlockState): BlockKind {
        if (state.fluidState.`is`(FluidTags.LAVA) || state.`is`(BlockTags.FIRE) || state.block in hazardBlocks) {
            return BlockKind.HAZARD
        }
        if (state.`is`(BlockTags.CLIMBABLE)) return BlockKind.CLIMB
        val shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)
        if (shape.isEmpty) return BlockKind.OPEN
        val top = shape.max(Direction.Axis.Y)
        return when {
            top <= LOW_FLOOR_TOP -> BlockKind.LOW_FLOOR
            top <= FULL_TOP -> BlockKind.FLOOR
            else -> BlockKind.BLOCKED
        }
    }
}

internal class LevelGridCapture(private val level: ClientLevel, val bounds: GridBounds) {
    private val grid = WalkGrid(bounds)
    private val columns = bounds.sizeX * bounds.sizeZ
    private var nextColumn = 0

    fun advance(cellBudget: Int): WalkGrid? {
        val end = min(columns, nextColumn + max(1, cellBudget / bounds.sizeY))
        while (nextColumn < end) {
            captureColumn(bounds.minX + nextColumn % bounds.sizeX, bounds.minZ + nextColumn / bounds.sizeX)
            nextColumn++
        }
        return if (nextColumn >= columns) grid else null
    }

    private fun captureColumn(x: Int, z: Int) {
        val chunk = level.chunkSource.getChunk(x shr 4, z shr 4, ChunkStatus.FULL, false)
        for (y in bounds.minY..bounds.maxY) {
            grid[x, y, z] = if (chunk == null) {
                BlockKind.BLOCKED
            } else {
                val section = chunk.getSection(chunk.getSectionIndex(y))
                if (section.hasOnlyAir()) BlockKind.OPEN else BlockKinds.of(section.getBlockState(x and 15, y and 15, z and 15))
            }
        }
    }

    companion object {
        fun clampToLevel(level: ClientLevel, bounds: GridBounds): GridBounds = bounds.copy(
            minY = bounds.minY.coerceIn(level.minY, level.maxY),
            maxY = bounds.maxY.coerceIn(level.minY, level.maxY),
        )
    }
}
