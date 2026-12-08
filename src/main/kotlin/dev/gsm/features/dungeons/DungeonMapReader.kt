package dev.gsm.features.dungeons

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.item.Items
import net.minecraft.world.level.saveddata.maps.MapId

internal class DungeonMapReader {
    private class Cached(val id: MapId, val colors: ByteArray, val rooms: List<DungeonMapRoom>)

    private var cached: Cached? = null

    fun rooms(level: ClientLevel, player: LocalPlayer): List<DungeonMapRoom> {
        val stack = player.inventory.getItem(MAP_SLOT)
        val id = if (stack.`is`(Items.FILLED_MAP)) stack.get(DataComponents.MAP_ID) else null
        if (id == null) return cached?.rooms.orEmpty()
        if (cached?.id != id) cached = null
        val map = level.getMapData(id) ?: return cached?.rooms.orEmpty()
        val previous = cached
        if (previous == null || !previous.colors.contentEquals(map.colors)) {
            val colors = map.colors.copyOf()
            cached = Cached(id, colors, DungeonMapParser.parse(colors)?.rooms.orEmpty())
        }
        return cached?.rooms.orEmpty()
    }

    fun clear() {
        cached = null
    }

    private companion object {
        const val MAP_SLOT = 8
    }
}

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
