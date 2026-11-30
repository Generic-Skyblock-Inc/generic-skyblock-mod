package dev.gsm.features.dungeons.run

import dev.gsm.core.skyblock.ActionbarParser
import dev.gsm.features.dungeons.DungeonClass
import dev.gsm.features.dungeons.DungeonMapCell
import dev.gsm.features.dungeons.DungeonMapRoom
import dev.gsm.features.dungeons.IdentifiedRoom
import dev.gsm.features.dungeons.RoomCheckmark
import dev.gsm.features.dungeons.RoomTile
import dev.gsm.features.dungeons.RoomType

internal class RoomClearWatcher {
    private val checkmarks = mutableMapOf<DungeonMapCell, RoomCheckmark>()

    fun observe(rooms: List<DungeonMapRoom>, playerCell: DungeonMapCell): RoomCheckmark? {
        var cleared: RoomCheckmark? = null
        for (room in rooms) {
            val previous = checkmarks.put(room.markerCell, room.checkmark) ?: continue
            if (playerCell !in room.cells || room.type in IGNORED_TYPES) continue
            if (rank(room.checkmark) > rank(previous)) cleared = room.checkmark
        }
        return cleared
    }

    fun clear() = checkmarks.clear()

    private fun rank(checkmark: RoomCheckmark): Int = when (checkmark) {
        RoomCheckmark.NONE, RoomCheckmark.FAILED -> 0
        RoomCheckmark.WHITE -> 1
        RoomCheckmark.GREEN -> 2
    }

    private companion object {
        val IGNORED_TYPES = setOf(RoomType.ENTRANCE, RoomType.FAIRY, RoomType.EMPTY, RoomType.UNEXPLORED)
    }
}

internal class RoomSecretsWatcher {
    private var room: DungeonMapCell? = null
    private var total = 0
    private var missingSeen = false

    fun observe(roomKey: DungeonMapCell?, secrets: ActionbarParser.Secrets?): Boolean {
        if (secrets == null || secrets.total <= 0) return false
        if (roomKey != room || secrets.total != total) {
            room = roomKey
            total = secrets.total
            missingSeen = false
        }
        if (secrets.found < secrets.total) {
            missingSeen = true
            return false
        }
        if (!missingSeen) return false
        missingSeen = false
        return true
    }

    fun clear() {
        room = null
        total = 0
        missingSeen = false
    }
}

internal class IdentifiedRoomTracker(private val retryTicks: Long) {
    private val known = mutableMapOf<RoomTile, IdentifiedRoom>()
    private var tile: RoomTile? = null
    private var nextAttemptTick = 0L

    var current: IdentifiedRoom? = null
        private set

    fun update(playerTile: RoomTile, tick: Long, identify: (RoomTile) -> IdentifiedRoom?): IdentifiedRoom? {
        if (playerTile != tile) {
            tile = playerTile
            current = known[playerTile]
            nextAttemptTick = tick
        }
        if (current != null || tick < nextAttemptTick) return null
        nextAttemptTick = tick + retryTicks
        val room = identify(playerTile) ?: return null
        room.tiles.forEach { known[it] = room }
        current = room
        return room
    }

    fun clear() {
        known.clear()
        tile = null
        current = null
        nextAttemptTick = 0
    }
}

internal class RareRoomAlerts {
    private val alerted = mutableSetOf<String>()

    fun shouldAlert(roomName: String): Boolean = roomName in RARE_ROOMS && alerted.add(roomName)

    fun clear() = alerted.clear()

    companion object {
        val RARE_ROOMS = setOf("Trinity", "Tomioka", "Duncan")
    }
}

internal object DupeClasses {
    fun find(teammates: Map<String, DungeonClass>): Map<DungeonClass, Int> =
        teammates.values.groupingBy { it }.eachCount().filterValues { it > 1 }.toSortedMap()

    fun describe(dupes: Map<DungeonClass, Int>): String =
        dupes.entries.joinToString(", ") { (dungeonClass, count) -> "$count ${dungeonClass.name.lowercase()}" }
}
