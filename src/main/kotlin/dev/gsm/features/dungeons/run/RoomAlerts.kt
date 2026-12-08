package dev.gsm.features.dungeons.run

import dev.gsm.core.skyblock.ActionbarParser
import dev.gsm.features.dungeons.DungeonClass
import dev.gsm.features.dungeons.DungeonMapCell
import dev.gsm.features.dungeons.DungeonMapRoom
import dev.gsm.features.dungeons.IdentifiedRoom
import dev.gsm.features.dungeons.RoomCheckmark
import dev.gsm.features.dungeons.RoomTile
import dev.gsm.features.dungeons.RoomType
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText

internal class RoomClearWatcher {
    private val checkmarks = mutableMapOf<DungeonMapCell, RoomCheckmark>()

    fun observe(rooms: List<DungeonMapRoom>, playerCell: DungeonMapCell): RoomCheckmark? {
        var cleared: RoomCheckmark? = null
        for (room in rooms) {
            val key = room.cells.minWithOrNull(cellOrder) ?: continue
            val previous = checkmarks[key]
            if (previous != null && rank(room.checkmark) <= rank(previous)) continue
            checkmarks[key] = room.checkmark
            if (previous == null) continue
            if (playerCell !in room.cells || room.type in IGNORED_TYPES) continue
            cleared = room.checkmark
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
        val cellOrder = compareBy(DungeonMapCell::x, DungeonMapCell::y)
        val IGNORED_TYPES = setOf(RoomType.ENTRANCE, RoomType.FAIRY, RoomType.EMPTY, RoomType.UNEXPLORED)
    }
}

internal class RoomSecretsWatcher {
    private val completed = mutableSetOf<DungeonMapCell>()
    private var room: DungeonMapCell? = null
    private var total = 0
    private var missingSeen = false

    fun observe(roomKey: DungeonMapCell?, secrets: ActionbarParser.Secrets?): Boolean {
        if (roomKey != room) {
            room = roomKey
            total = 0
            missingSeen = false
        }
        if (secrets == null || secrets.total <= 0 || secrets.found !in 0..secrets.total) return false
        if (roomKey != null && roomKey in completed) return false
        if (secrets.total != total) {
            total = secrets.total
            missingSeen = false
        }
        if (secrets.found < secrets.total) {
            missingSeen = true
            return false
        }
        if (!missingSeen) return false
        missingSeen = false
        return roomKey == null || completed.add(roomKey)
    }

    fun clear() {
        completed.clear()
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

internal object RoomInfoLines {
    fun lines(roomName: String?, found: Int?, total: Int?): List<HudLine> = buildList {
        if (roomName != null) add(HudText.text(roomName.lowercase(), HudText.AQUA))
        if (found != null && total != null && total > 0) add(HudText.line("secrets", "$found/$total", HudText.progressColor(found, total)))
    }
}

internal object DupeClasses {
    fun find(teammates: Map<String, DungeonClass>): Map<DungeonClass, Int> =
        teammates.values.groupingBy { it }.eachCount().filterValues { it > 1 }.toSortedMap()

    fun describe(dupes: Map<DungeonClass, Int>): String =
        dupes.entries.joinToString(", ") { (dungeonClass, count) -> "$count ${dungeonClass.name.lowercase()}" }
}
