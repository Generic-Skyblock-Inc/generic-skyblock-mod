package dev.gsm.features.dungeons

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal object PartyFinderParser {
    enum class Availability { OPEN, REQUIREMENTS, FULL }

    enum class Activity(val capacity: Int) { DUNGEON(5), KUUDRA(4) }

    data class Member(val player: String, val dungeonClass: DungeonClass, val level: Int)

    data class Party(
        val activity: Activity,
        val floor: String?,
        val note: String,
        val requiredCatacombsLevel: Int,
        val requiredClassLevel: Int,
        val members: List<Member>,
        val availability: Availability,
    ) {
        val missingClasses = if (activity == Activity.DUNGEON) {
            classOrder.filter { dungeonClass -> members.none { it.dungeonClass == dungeonClass } }
        } else {
            emptyList()
        }
        val averageClassLevel = members.takeIf { activity == Activity.DUNGEON && it.isNotEmpty() }?.map(Member::level)?.average()
        val joinable get() = availability == Availability.OPEN

        fun matchesFilter(minCataLevel: Double, excludeNoteKeywords: List<String>): Boolean =
            requiredCatacombsLevel >= minCataLevel && excludeNoteKeywords.none { note.contains(it, ignoreCase = true) }

        fun isMissing(dungeonClass: DungeonClass?): Boolean = dungeonClass != null && dungeonClass in missingClasses
    }

    data class Join(val player: String, val className: String, val level: Int)

    private val classOrder = listOf(DungeonClass.MAGE, DungeonClass.ARCHER, DungeonClass.BERSERK, DungeonClass.HEALER, DungeonClass.TANK)
    private val floor = pattern("""(?:Selected\s+)?Floor:\s*(.+)|((?:Floor\s+)?Entrance|Floor\s+[IVX\d]+)""")
    private val floorNumber = pattern("""(?:Floor\s+)?([IVX]+|\d+)""")
    private val note = pattern("""Note:\s*(.*)""")
    private val catacombsLevel = pattern("""(?:Dungeon|Catacombs) Level Required:\s*(\d+)""")
    private val blockedDungeonLevel = pattern("""Requires (?:Dungeon|Catacombs) Level\s+(\d+).*""")
    private val classLevel = pattern("""Class Level Required:\s*(\d+)""")
    private val membersHeader = pattern("""Members\s*:""")
    private val member = pattern("""(?:\[[^]]+]\s+)*(\w{1,16}):\s*(Archer|Berserk(?:er)?|Mage|Healer|Tank)\s*\(.*?(\d+).*?\)""")
    private val full = pattern("""(?:(?:This )?Party(?: is(?: already)?)?\s+)?Full[.!]?""")
    private val blocked = pattern("""Requires .+|You (?:do not|don't) meet the requirements?[.!]?|Complete previous floor first[.!]?""")
    private val classSelector = pattern("""View and select a dungeon class\.""")
    private val selectedClass = pattern("""Currently Selected:\s*(\w+)""")
    private val groupJoin = pattern("""Party Finder\s*>\s*(?:\[[^]]+]\s+)*(\w{1,16}) joined the dungeon group! \((Archer|Berserk(?:er)?|Mage|Healer|Tank) Level (\d+)\)""")

    fun isPartyFinder(title: String): Boolean = stripFormatting(title).contains("Party Finder", ignoreCase = true)

    fun parse(lore: List<String>): Party? {
        if (lore.isEmpty()) return null
        val lines = lore.map { stripFormatting(it).trim() }
        val members = lines.mapNotNull { line ->
            val (player, role, level) = member.matchEntire(line)?.destructured ?: return@mapNotNull null
            Member(player, parseClass(role) ?: return@mapNotNull null, level.toIntOrNull() ?: return@mapNotNull null)
        }.distinctBy { it.player.lowercase() }
        val floorName = lines.firstNotNullOfOrNull { line ->
            floor.matchEntire(line)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
        }
        if (lines.none(membersHeader::matches) && (floorName == null || members.isEmpty())) return null

        val activity = if (floorName == null) Activity.KUUDRA else Activity.DUNGEON
        val availability = when {
            members.size >= activity.capacity || lines.any(full::matches) -> Availability.FULL
            lines.any(blocked::matches) -> Availability.REQUIREMENTS
            else -> Availability.OPEN
        }
        return Party(
            activity,
            floorName,
            lines.firstNotNullOfOrNull { note.matchEntire(it)?.groupValues?.get(1) }.orEmpty(),
            readLevel(lines, catacombsLevel) ?: readLevel(lines, blockedDungeonLevel) ?: 0,
            readLevel(lines, classLevel) ?: 0,
            members,
            availability,
        )
    }

    fun parseDungeonFloor(lore: List<String>): DungeonFloor? {
        if (lore.isEmpty()) return null
        val lines = lore.map { stripFormatting(it).trim() }
        val floorText = lines.firstNotNullOfOrNull { line ->
            floor.matchEntire(line)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
        } ?: return null
        if (floorText.contains("Entrance", ignoreCase = true)) return DungeonFloor.E
        val token = floorNumber.find(floorText)?.groupValues?.get(1) ?: return null
        val number = token.toIntOrNull() ?: SkyBlockNumbers.parseRomanNumeral(token) ?: return null
        if (number !in 1..7) return null
        val master = lines.any { it.contains("Master Mode", ignoreCase = true) }
        val target = "${if (master) "M" else "F"}$number"
        return DungeonFloor.entries.firstOrNull { it.name == target }
    }

    fun parseSelectedClass(lore: List<String>): DungeonClass? {
        val lines = lore.map { stripFormatting(it).trim() }
        if (lines.none(classSelector::matches)) return null
        return lines.firstNotNullOfOrNull { line ->
            selectedClass.matchEntire(line)?.groupValues?.get(1)?.let(::parseClass)
        }
    }

    fun parseJoin(message: String): Join? {
        val (player, className, level) = groupJoin.matchEntire(stripFormatting(message).trim())?.destructured ?: return null
        return Join(player, className, level.toIntOrNull() ?: return null)
    }

    fun excludedKeywords(value: String): List<String> = value.split(',').map(String::trim).filter(String::isNotEmpty)

    private fun parseClass(name: String): DungeonClass? =
        if (name.equals("Berserker", ignoreCase = true)) DungeonClass.BERSERK
        else DungeonClass.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }

    private fun readLevel(lines: List<String>, pattern: Regex): Int? =
        lines.firstNotNullOfOrNull { pattern.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }

    private fun pattern(value: String) = Regex(value, RegexOption.IGNORE_CASE)
}
