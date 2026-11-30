package dev.gsm.features.dungeons.map

import dev.gsm.features.dungeons.DungeonClass
import dev.gsm.features.dungeons.DungeonMapPlayer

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
