package dev.gsm.features.dungeons

internal object WitherDoorRoute {
    fun next(closedDoors: Collection<DoorSpot>, rooms: List<DungeonMapRoom>): DoorSpot? {
        val discovered = rooms.filter { it.type != RoomType.UNEXPLORED }.flatMapTo(mutableSetOf(), DungeonMapRoom::cells)
        return closedDoors.singleOrNull { door -> sides(door).count { it in discovered } == 1 }
    }

    private fun sides(door: DoorSpot): List<DungeonMapCell> {
        val tile = RoomTile.at(door.x, door.z)
        val beyond = if (door.x == tile.maxX) DungeonMapCell(tile.x + 1, tile.z) else DungeonMapCell(tile.x, tile.z + 1)
        return listOf(DungeonMapCell(tile.x, tile.z), beyond)
    }
}
