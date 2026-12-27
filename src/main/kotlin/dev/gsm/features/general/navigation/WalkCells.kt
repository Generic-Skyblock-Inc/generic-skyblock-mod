package dev.gsm.features.general.navigation

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.tags.BlockTags
import net.minecraft.tags.FluidTags
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import java.util.IdentityHashMap
import kotlin.math.floor

internal enum class CellKind {
    OPEN,
    EDGED,
    THIN_FLOOR,
    LOW_SOLID,
    CLIMB,
    WATER,
    SOLID,
    TALL_SOLID,
    HAZARD,
    UNLOADED;

    val passable: Boolean get() = this == OPEN || this == EDGED || this == CLIMB || this == WATER
    val holdsFeet: Boolean get() = passable || this == LOW_SOLID || this == THIN_FLOOR
    val blocksBody: Boolean get() = this == SOLID || this == TALL_SOLID || this == HAZARD
}

internal interface WalkProbe {
    fun cell(x: Int, y: Int, z: Int): CellKind
    fun canSee(from: GraphVec, to: GraphVec): Boolean
    fun refresh() = Unit
}

internal object NoOpWalkProbe : WalkProbe {
    override fun cell(x: Int, y: Int, z: Int): CellKind = CellKind.UNLOADED
    override fun canSee(from: GraphVec, to: GraphVec): Boolean = true
}

internal class BlockCells {
    private val cache = IdentityHashMap<BlockState, CellKind>()

    fun kind(state: BlockState): CellKind = cache.getOrPut(state) { classify(state) }

    private fun classify(state: BlockState): CellKind {
        if (state.fluidState.`is`(FluidTags.LAVA) || state.`is`(BlockTags.FIRE) || state.block in hazards) return CellKind.HAZARD
        if (state.`is`(BlockTags.CLIMBABLE)) return CellKind.CLIMB
        val shape = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)
        if (shape.isEmpty) return if (state.fluidState.`is`(FluidTags.WATER)) CellKind.WATER else CellKind.OPEN
        val top = shape.max(Direction.Axis.Y)
        val leavesMiddleFree = shape.toAabbs().none { it.maxX > MIDDLE_MIN && it.minX < MIDDLE_MAX && it.maxZ > MIDDLE_MIN && it.minZ < MIDDLE_MAX }
        return when {
            leavesMiddleFree -> CellKind.EDGED
            top <= THIN_TOP -> CellKind.THIN_FLOOR
            top <= LOW_TOP -> CellKind.LOW_SOLID
            top <= FULL_TOP -> CellKind.SOLID
            else -> CellKind.TALL_SOLID
        }
    }

    private companion object {
        const val MIDDLE_MIN = 0.2
        const val MIDDLE_MAX = 0.8
        const val THIN_TOP = 0.2
        const val LOW_TOP = 0.5625
        const val FULL_TOP = 1.05
        val hazards = setOf(
            Blocks.MAGMA_BLOCK, Blocks.CACTUS, Blocks.COBWEB, Blocks.SWEET_BERRY_BUSH, Blocks.POWDER_SNOW, Blocks.WITHER_ROSE,
        )
    }
}

internal data class MovementProfile(
    val maxJumpBlocks: Int,
    val jumpPeakHeight: Double,
    val canClearFence: Boolean,
    val maxSafeDrop: Int = DEFAULT_MAX_DROP,
) {
    companion object {
        const val BASE_JUMP_VELOCITY = 0.42
        const val JUMP_BOOST_PER_LEVEL = 0.1
        const val FENCE_CLEARANCE_HEIGHT = 1.55
        const val DEFAULT_MAX_DROP = 4

        val DEFAULT = fromJumpVelocity(BASE_JUMP_VELOCITY)

        fun fromJumpBoost(baseJumpStrength: Double = BASE_JUMP_VELOCITY, jumpBoostAmplifier: Int? = null): MovementProfile {
            val base = if (baseJumpStrength.isFinite() && baseJumpStrength > 0.0) baseJumpStrength else BASE_JUMP_VELOCITY
            val bonus = if (jumpBoostAmplifier != null && jumpBoostAmplifier >= 0) {
                (jumpBoostAmplifier + 1) * JUMP_BOOST_PER_LEVEL
            } else 0.0
            return fromJumpVelocity(base + bonus)
        }

        fun fromJumpVelocity(vy0: Double): MovementProfile {
            var y = 0.0
            var vy = vy0.coerceIn(0.1, 1.5)
            var ticks = 0
            while (vy > 0.0 && ticks++ < 64) {
                y += vy
                vy = (vy - 0.08) * 0.98
            }
            return MovementProfile(
                maxJumpBlocks = floor(y).toInt().coerceIn(1, 6),
                jumpPeakHeight = y,
                canClearFence = y >= FENCE_CLEARANCE_HEIGHT,
            )
        }
    }
}
