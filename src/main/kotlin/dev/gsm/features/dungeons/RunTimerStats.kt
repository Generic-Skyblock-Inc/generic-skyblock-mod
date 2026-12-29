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
    private val unmatched = mutableMapOf<Pair<String, Int>, Int>()
    private var lastSecond = -1L

    var bonusWitherFound = 0
        private set

    val totals: List<Pair<String, Int>> get() = unlocked.entries.sortedByDescending { it.value }.map { it.key to it.value }

    fun observe(
        raw: String,
        playerName: String,
        inRun: Boolean = DungeonState.realElapsedMs() != null && !DungeonState.runFinished,
        second: Long = System.currentTimeMillis() / 1000,
    ) {
        val line = stripFormatting(raw).trim()
        if (bonusWither.matches(line)) {
            bonusWitherFound++
            return
        }
        val found = foundEssence.matchEntire(line)
        if (found != null) {
            if (!inRun) return
            val (amount, type) = found.destructured
            record(type.lowercase(), amount.toIntOrNull() ?: return, second, found = true)
            return
        }
        val match = unlockedEssence.matchEntire(line) ?: return
        val (name, type, amount) = match.destructured
        if (!name.equals(playerName, ignoreCase = true) && name != YOU) return
        record(type.lowercase(), amount.replace(",", "").toIntOrNull() ?: return, second, found = false)
    }

    private fun record(type: String, amount: Int, second: Long, found: Boolean) {
        if (second != lastSecond) {
            unmatched.clear()
            lastSecond = second
        }
        val key = type to amount
        val balance = unmatched[key] ?: 0
        val delta = if (found) 1 else -1
        unmatched[key] = balance + delta
        if (balance * delta >= 0) unlocked.merge(type, amount, Int::plus)
    }

    fun clear() {
        unlocked.clear()
        unmatched.clear()
        bonusWitherFound = 0
    }

    private companion object {
        const val YOU = "You"
        val foundEssence = Regex("""ESSENCE! You found x(\d+) (Ice|Diamond|Gold|Spider) Essence!""")
        val unlockedEssence = Regex("""(?:\[[^]]+]\s+)*(\w{1,16}) unlocked (\w+) Essence x([\d,]+)!""")
        val bonusWither = Regex("""(?:\[[^]]+]\s+)*\w{1,16} found a Wither Essence! Everyone gains an extra essence!""")
    }
}
