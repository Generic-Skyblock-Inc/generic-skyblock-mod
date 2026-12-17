package dev.gsm.features.hud.scoreboard

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal data class QuiverStatus(val arrow: String, val amount: Int)

internal object QuiverReader {
    private val activeArrow = Regex("""Active Arrow: (.+) \(([\d,]+)\)""")

    fun read(lore: List<String>): QuiverStatus? = lore.firstNotNullOfOrNull { line ->
        val match = activeArrow.matchEntire(stripFormatting(line).trim()) ?: return@firstNotNullOfOrNull null
        val amount = SkyBlockNumbers.parseGroupedInt(match.groupValues[2]) ?: return@firstNotNullOfOrNull null
        QuiverStatus(match.groupValues[1], amount)
    }
}

internal data class SlayerStats(val level: Int? = null, val nextLevelXp: String? = null, val meterXp: String? = null)

internal class SlayerStatsTracker {
    private val stats = mutableMapOf<String, SlayerStats>()

    fun onChat(raw: String, activeFamily: String?) {
        val line = stripFormatting(raw).trim()
        levelLine.matchEntire(line)?.let { match ->
            val family = match.groupValues[1]
            val next = match.groupValues[3].takeIf(String::isNotEmpty)
            stats[family] = stats[family].orEmpty().copy(level = match.groupValues[2].toIntOrNull(), nextLevelXp = next)
            return
        }
        val family = activeFamily ?: return
        meterLine.matchEntire(line)?.let { stats[family] = stats[family].orEmpty().copy(meterXp = it.groupValues[1]) }
    }

    fun stats(family: String?): SlayerStats? = family?.let(stats::get)

    fun reset() = stats.clear()

    private fun SlayerStats?.orEmpty() = this ?: SlayerStats()

    companion object {
        private val levelLine = Regex("""(\w+) Slayer LVL (\d+) - (?:Next LVL in ([\d,]+) XP!|LVL MAXED OUT!)""")
        private val meterLine = Regex("""RNG Meter - ([\d,]+) Stored XP""")
        private val families = listOf(
            "Revenant Horror" to "Zombie", "Atoned Horror" to "Zombie", "Tarantula Broodfather" to "Spider",
            "Sven Packmaster" to "Wolf", "Packmaster Soul" to "Wolf", "Voidgloom Seraph" to "Enderman", "Inferno Demonlord" to "Blaze",
            "Riftstalker Bloodfiend" to "Vampire",
        )

        fun family(questLines: List<String>): String? = questLines.firstOrNull()?.let { boss ->
            families.firstOrNull { (name, _) -> boss.startsWith(name) }?.second
        }
    }
}
