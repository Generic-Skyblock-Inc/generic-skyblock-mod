package dev.gsm.features.dungeons

import dev.gsm.util.stripFormatting

internal data class ClassMilestone(val dungeonClass: DungeonClass, val number: Int)

internal object ClassMilestoneParser {
    const val MAX_MILESTONE = 9
    private val milestone = Regex("""(Healer|Tank|Mage|Archer|Berserk) Milestone ([❶-❿]):.*""")

    fun parse(raw: String): ClassMilestone? {
        val match = milestone.matchEntire(stripFormatting(raw).trim()) ?: return null
        val dungeonClass = DungeonClass.valueOf(match.groupValues[1].uppercase())
        return ClassMilestone(dungeonClass, match.groupValues[2].single() - '❶' + 1)
    }
}

internal class RunEssence {
    private val unlocked = mutableMapOf<String, Int>()

    var bonusWitherFound = 0
        private set

    val totals: List<Pair<String, Int>> get() = unlocked.entries.sortedByDescending { it.value }.map { it.key to it.value }

    fun observe(raw: String, playerName: String) {
        val line = stripFormatting(raw).trim()
        if (bonusWither.matches(line)) {
            bonusWitherFound++
            return
        }
        val match = unlockedEssence.matchEntire(line) ?: return
        val (name, type, amount) = match.destructured
        if (!name.equals(playerName, ignoreCase = true) && name != YOU) return
        unlocked.merge(type.lowercase(), amount.replace(",", "").toInt(), Int::plus)
    }

    fun clear() {
        unlocked.clear()
        bonusWitherFound = 0
    }

    private companion object {
        const val YOU = "You"
        val unlockedEssence = Regex("""(?:\[[^]]+]\s+)*(\w{1,16}) unlocked (\w+) Essence x([\d,]+)!""")
        val bonusWither = Regex("""(?:\[[^]]+]\s+)*\w{1,16} found a Wither Essence! Everyone gains an extra essence!""")
    }
}
