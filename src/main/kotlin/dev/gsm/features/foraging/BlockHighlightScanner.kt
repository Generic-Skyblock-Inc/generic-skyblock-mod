package dev.gsm.features.foraging

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.chunk.status.ChunkStatus

internal class BlockHighlightScanner<K : Any>(private val radiusChunks: Int, private val chunksPerTick: Int) {
    fun interface Classifier<K : Any> {
        fun classify(level: ClientLevel, pos: BlockPos, state: BlockState): K?
    }

    private val offsets: List<Pair<Int, Int>> = buildList {
        for (dx in -radiusChunks..radiusChunks) for (dz in -radiusChunks..radiusChunks) add(dx to dz)
    }.sortedBy { (dx, dz) -> dx * dx + dz * dz }
    private val found = ChunkHighlights<K>()
    private var cursor = 0

    @Volatile
    var highlights: Map<BlockPos, K> = emptyMap()
        private set

    fun tick(level: ClientLevel, center: ChunkPos, candidate: (BlockState) -> Boolean, classifier: Classifier<K>) {
        found.removeIf { key ->
            maxOf(kotlin.math.abs(ChunkPos.getX(key) - center.x()), kotlin.math.abs(ChunkPos.getZ(key) - center.z())) > radiusChunks
        }
        repeat(chunksPerTick) {
            val (dx, dz) = offsets[cursor]
            cursor = (cursor + 1) % offsets.size
            val chunkX = center.x() + dx
            val chunkZ = center.z() + dz
            val key = ChunkPos.pack(chunkX, chunkZ)
            val chunk = level.chunkSource.getChunk(chunkX, chunkZ, ChunkStatus.FULL, false)
            if (chunk == null) {
                found.remove(key)
                return@repeat
            }
            val inChunk = HashMap<BlockPos, K>()
            chunk.findBlocks(candidate) { pos, state ->
                val immutable = pos.immutable()
                classifier.classify(level, immutable, state)?.let { inChunk[immutable] = it }
            }
            found.put(key, inChunk)
        }
        highlights = found.merged()
    }

    fun clear() {
        found.clear()
        cursor = 0
        highlights = emptyMap()
    }
}

internal class ChunkHighlights<K : Any> {
    private val chunks = HashMap<Long, Map<BlockPos, K>>()
    private var merged: Map<BlockPos, K> = emptyMap()
    private var changed = false

    fun put(chunk: Long, highlights: Map<BlockPos, K>) {
        val previous = if (highlights.isEmpty()) chunks.remove(chunk) else chunks.put(chunk, highlights)
        if ((previous ?: emptyMap()) != highlights) changed = true
    }

    fun remove(chunk: Long) {
        if (chunks.remove(chunk) != null) changed = true
    }

    fun removeIf(predicate: (Long) -> Boolean) {
        if (chunks.keys.removeIf(predicate)) changed = true
    }

    fun merged(): Map<BlockPos, K> {
        if (changed) {
            merged = chunks.values.fold(HashMap()) { all, chunk -> all.apply { putAll(chunk) } }
            changed = false
        }
        return merged
    }

    fun clear() {
        chunks.clear()
        merged = emptyMap()
        changed = false
    }
}
