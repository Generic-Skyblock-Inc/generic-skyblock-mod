package dev.gsm.features.foraging

import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB

internal fun BlockCoord.toBlockPos() = BlockPos(x, y, z)

internal fun <K : Any> GizmoPrimitives.emitBlockHighlights(
    level: ClientLevel, highlights: Map<BlockPos, K>, color: (K) -> Int, highlightAt: (BlockPos, BlockState) -> K?,
) {
    for ((pos, kind) in highlights) {
        val state = level.getBlockState(pos)
        if (highlightAt(pos, state) != kind) continue
        val argb = color(kind)
        WorldRenderUtil.emitBox(this, blockBox(level, pos, state), argb, ColorUtil.withAlpha(argb, 0x66))
    }
}

private fun blockBox(level: ClientLevel, pos: BlockPos, state: BlockState): AABB {
    val shape = state.getShape(level, pos)
    val local = if (shape.isEmpty) AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0) else shape.bounds()
    return local.move(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble())
}
