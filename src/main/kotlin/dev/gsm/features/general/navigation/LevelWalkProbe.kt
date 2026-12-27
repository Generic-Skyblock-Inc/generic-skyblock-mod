package dev.gsm.features.general.navigation

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.status.ChunkStatus
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.shapes.CollisionContext

internal class LevelWalkProbe(val level: ClientLevel) : WalkProbe {
    private var lastChunkX = Int.MIN_VALUE
    private var lastChunkZ = Int.MIN_VALUE
    private var lastChunk: LevelChunk? = null

    override fun cell(x: Int, y: Int, z: Int): CellKind {
        if (y < level.minY || y > level.maxY) return CellKind.SOLID
        val cx = x shr 4
        val cz = z shr 4
        if (cx != lastChunkX || cz != lastChunkZ || lastChunk == null) {
            lastChunkX = cx
            lastChunkZ = cz
            lastChunk = level.chunkSource.getChunk(cx, cz, ChunkStatus.FULL, false)
        }
        val chunk = lastChunk ?: return CellKind.UNLOADED
        val section = chunk.getSection(chunk.getSectionIndex(y))
        if (section.hasOnlyAir()) return CellKind.OPEN
        return cells.kind(section.getBlockState(x and 15, y and 15, z and 15))
    }

    override fun canSee(from: GraphVec, to: GraphVec): Boolean {
        if (from.distanceSq(to) > MAX_VIEW_DISTANCE_SQ) return false
        val clip = ClipContext(from.toVec3(), to.toVec3(), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty())
        return level.clip(clip).type == HitResult.Type.MISS
    }

    override fun refresh() {
        lastChunk = null
    }

    private companion object {
        const val MAX_VIEW_DISTANCE_SQ = 150.0 * 150.0
        val cells = BlockCells()
    }
}
