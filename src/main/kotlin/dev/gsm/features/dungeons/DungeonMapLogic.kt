package dev.gsm.features.dungeons

import dev.gsm.core.skyblock.ActionbarParser
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ColorUtil

private val backgroundOpacity = 0.2..0.95

internal fun dungeonMapBackground(opacity: Double): Int =
    ColorUtil.withAlpha(UiTheme.popup, opacity.coerceIn(backgroundOpacity).toFloat())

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

internal data class MapTeammate(val name: String, val dungeonClass: DungeonClass?, val dead: Boolean)

internal enum class PlayerNameMode(val label: String) {
    HOLDING_LEAP("holding leap"),
    ALWAYS("always"),
    NEVER("never"),
    ;

    fun shows(holdingLeap: Boolean): Boolean = this == ALWAYS || this == HOLDING_LEAP && holdingLeap

    companion object {
        fun fromLabel(label: String): PlayerNameMode = entries.firstOrNull { it.label == label } ?: HOLDING_LEAP
    }
}

internal object DungeonMapTeam {
    private const val PARTY_SIZE = 5
    private const val DEAD = "dead"
    private val partyRow = Regex(
        """^\[\d+]\s+(?:\[[^]]+]\s+)*([A-Za-z0-9_]{1,16})\b.*\((Archer|Berserk(?:er)?|Mage|Healer|Tank|Dead|Empty)(?:\s+[IVXLCDM0-9]+)?\)$""",
        RegexOption.IGNORE_CASE,
    )

    fun parseTab(lines: List<String>): List<MapTeammate> = lines.asSequence()
        .mapNotNull { partyRow.matchEntire(it.trim()) }
        .map { match ->
            val (name, role) = match.destructured
            val dungeonClass = DungeonClass.entries.firstOrNull { role.uppercase().startsWith(it.name) }
            MapTeammate(name, dungeonClass, role.equals(DEAD, ignoreCase = true))
        }
        .distinctBy { it.name.lowercase() }
        .take(PARTY_SIZE)
        .toList()

    fun label(players: List<DungeonMapPlayer>, teammates: List<MapTeammate>, selfName: String): List<DungeonMapPlayer> {
        val self = teammates.firstOrNull { it.name.equals(selfName, ignoreCase = true) }
        val others = teammates.iterator()
        return players.map { player ->
            if (player.self) {
                player.copy(name = selfName, dungeonClass = self?.dungeonClass)
            } else {
                val teammate = others.asSequence().firstOrNull {
                    !it.name.equals(selfName, ignoreCase = true) && !it.dead && it.dungeonClass != null
                }
                player.copy(name = teammate?.name, dungeonClass = teammate?.dungeonClass)
            }
        }
    }
}

internal data class MapLeapMarker(val name: String, val x: Float, val y: Float)

internal object DungeonMapLeap {
    fun pick(markers: List<MapLeapMarker>, x: Float, y: Float, radius: Float): String? {
        val radiusSq = radius * radius
        return markers
            .map { it to distanceSq(it, x, y) }
            .filter { (_, distance) -> distance <= radiusSq }
            .minByOrNull { (_, distance) -> distance }
            ?.first?.name
    }

    private fun distanceSq(marker: MapLeapMarker, x: Float, y: Float): Float {
        val dx = marker.x - x
        val dy = marker.y - y
        return dx * dx + dy * dy
    }
}
