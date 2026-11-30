package dev.gsm.features.dungeons.map

import dev.gsm.features.dungeons.DungeonRoomCatalog
import dev.gsm.features.dungeons.RoomIdentity
import dev.gsm.features.dungeons.RoomTile
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.core.registries.BuiltInRegistries

internal class DungeonMapRoomScanner {
    private val identities = mutableMapOf<RoomTile, MapRoomIdentity>()

    operator fun get(tile: RoomTile): MapRoomIdentity? = identities[tile]

    fun scan(level: ClientLevel) {
        for (z in GRID) for (x in GRID) {
            val tile = RoomTile(x, z)
            if (tile in identities) continue
            if (!level.chunkSource.hasChunk(SectionPos.blockToSectionCoord(tile.centerX), SectionPos.blockToSectionCoord(tile.centerZ))) continue
            val core = RoomIdentity.roomCore { y -> blockId(level, BlockPos(tile.centerX, y, tile.centerZ)) }
            if (core.highestY == null) continue
            val room = DungeonRoomCatalog.bundled[core.hash] ?: continue
            identities[tile] = MapRoomIdentity(room.name, room.maxSecrets)
        }
    }

    fun clear() = identities.clear()

    private fun blockId(level: ClientLevel, pos: BlockPos): String =
        BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).block).toString()

    private companion object {
        val GRID = 0..5
    }
}
