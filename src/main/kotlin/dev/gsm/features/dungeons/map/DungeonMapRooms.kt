package dev.gsm.features.dungeons.map

import dev.gsm.core.skyblock.ActionbarParser

internal data class MapRoomIdentity(val name: String, val maxSecrets: Int)

internal enum class RoomTextMode(val label: String) {
    NAME_AND_SECRETS("name and secrets"),
    NAME("name"),
    SECRETS("secrets"),
    ;

    companion object {
        fun fromLabel(label: String): RoomTextMode = entries.firstOrNull { it.label == label } ?: NAME_AND_SECRETS
    }
}

internal class RoomSecretTracker {
    private val found = mutableMapOf<String, Int>()
    private var current: String? = null
    private var skipStaleReading = false
    private var lastTotal: Int? = null

    fun enter(room: MapRoomIdentity?) {
        if (room?.name == current) return
        current = room?.name
        skipStaleReading = room != null
    }

    fun observe(secrets: ActionbarParser.Secrets, room: MapRoomIdentity?) {
        if (secrets.total <= 0 || secrets.found !in 0..secrets.total) return
        val sameTotal = secrets.total == lastTotal
        lastTotal = secrets.total
        if (room == null || room.name != current || room.maxSecrets != secrets.total) return
        if (skipStaleReading) {
            skipStaleReading = false
            if (sameTotal) return
        }
        if (secrets.found > (found[room.name] ?: -1)) found[room.name] = secrets.found
    }

    fun completed(room: MapRoomIdentity) {
        found[room.name] = room.maxSecrets
    }

    fun found(room: MapRoomIdentity): Int? = found[room.name]

    fun clear() {
        found.clear()
        current = null
        skipStaleReading = false
        lastTotal = null
    }
}

internal object DungeonMapRoomText {
    fun lines(mode: RoomTextMode, room: MapRoomIdentity, found: Int?): List<String> {
        val secrets = if (room.maxSecrets > 0) "${found ?: "?"}/${room.maxSecrets}" else null
        val name = room.name.lowercase().split(' ').filter(String::isNotEmpty)
        return when (mode) {
            RoomTextMode.NAME_AND_SECRETS -> name + listOfNotNull(secrets)
            RoomTextMode.NAME -> name
            RoomTextMode.SECRETS -> listOfNotNull(secrets)
        }
    }
}
