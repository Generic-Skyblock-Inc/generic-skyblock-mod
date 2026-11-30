package dev.gsm.features.dungeons

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.block.Blocks

internal class DungeonRoomTracker {
    private val rooms = mutableMapOf<RoomTile, IdentifiedRoom>()
    private var currentTile: RoomTile? = null
    private var nextIdentifyAt = 0L
    private var tick = 0L

    var current: IdentifiedRoom? = null
        private set

    fun update(level: ClientLevel, player: Player) {
        tick++
        if (DungeonState.progress?.bossEntered == true) {
            current = null
            return
        }
        val tile = RoomTile.at(player.blockX, player.blockZ)
        if (tile != currentTile) {
            currentTile = tile
            current = rooms[tile]
            nextIdentifyAt = tick
        }
        if (current != null || tick < nextIdentifyAt) return
        nextIdentifyAt = tick + IDENTIFY_INTERVAL
        val room = identify(level, tile) ?: return
        room.tiles.forEach { rooms[it] = room }
        current = room
    }

    fun clear() {
        rooms.clear()
        current = null
        currentTile = null
        nextIdentifyAt = 0
        tick = 0
    }

    private fun identify(level: ClientLevel, tile: RoomTile): IdentifiedRoom? = DungeonWaypointLogic.identify(
        tile,
        DungeonRoomCatalog.bundled,
        coreAt = { column -> RoomIdentity.roomCore { y -> blockId(level, BlockPos(column.centerX, y, column.centerZ)) } },
        isClay = { level.getBlockState(BlockPos(it.x, it.y, it.z)).`is`(Blocks.DYED_TERRACOTTA.blue()) },
    )

    private fun blockId(level: ClientLevel, pos: BlockPos): String =
        BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).block).toString()

    private companion object {
        const val IDENTIFY_INTERVAL = 20L
    }
}
