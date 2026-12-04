package dev.gsm.features.dungeons.run

import dev.gsm.features.dungeons.DungeonRoomCatalog
import dev.gsm.features.dungeons.DungeonWaypointLogic
import dev.gsm.features.dungeons.IdentifiedRoom
import dev.gsm.features.dungeons.RoomIdentity
import dev.gsm.features.dungeons.RoomTile
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.level.block.Blocks

internal object LevelRoomIdentifier {
    fun identify(level: ClientLevel, tile: RoomTile): IdentifiedRoom? = DungeonWaypointLogic.identify(
        tile,
        DungeonRoomCatalog.bundled,
        coreAt = { column -> RoomIdentity.roomCore { y -> blockId(level, BlockPos(column.centerX, y, column.centerZ)) } },
        isClay = { level.getBlockState(BlockPos(it.x, it.y, it.z)).`is`(Blocks.DYED_TERRACOTTA.blue()) },
    )

    private fun blockId(level: ClientLevel, pos: BlockPos): String =
        BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).block).toString()
}
