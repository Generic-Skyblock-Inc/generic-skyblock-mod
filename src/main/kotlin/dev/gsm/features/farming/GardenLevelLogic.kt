package dev.gsm.features.farming

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal object GardenLevelLogic {
    const val OVERFLOW_EXP_PER_LEVEL = 10_000L

    data class Level(val level: Int, val progress: Long, val needed: Long, val overflow: Boolean) {
        val fraction: Double get() = progress.toDouble() / needed
    }

    private val menuName = Regex("""^Garden (?:Desk|Level (\S+))$""")
    private val progressTo = Regex("""^Progress to Level (\S+?):.*$""")
    private val progressBar = Regex("""^([\d,.]+[kKmM]?)/([\d,.]+[kKmM]?)$""")
    private val totalLine = Regex("""^[\d,]+$""")
    private val chatGain = Regex("""^\s+\+([\d,]+) Garden Experience$""")
    private const val MAX_LEVEL_LINE = "Max level reached!"

    fun expForLevel(tiers: List<Long>, level: Int): Long =
        tiers.take(level.coerceAtLeast(0)).sum() + (level - tiers.size).coerceAtLeast(0) * OVERFLOW_EXP_PER_LEVEL

    fun level(tiers: List<Long>, exp: Long): Level? {
        if (tiers.isEmpty() || exp < 0) return null
        val maxExp = expForLevel(tiers, tiers.size)
        val level = if (exp >= maxExp) tiers.size + ((exp - maxExp) / OVERFLOW_EXP_PER_LEVEL).toInt()
        else (1..tiers.size).last { expForLevel(tiers, it) <= exp }
        val start = expForLevel(tiers, level)
        return Level(level, exp - start, expForLevel(tiers, level + 1) - start, overflow = level >= tiers.size)
    }

    fun menuExp(tiers: List<Long>, name: String, lore: List<String>): Long? {
        if (tiers.isEmpty() || !menuName.matches(clean(name))) return null
        val lines = lore.map(::clean)
        val maxIndex = lines.indexOf(MAX_LEVEL_LINE)
        if (maxIndex >= 0) {
            val total = lines.drop(maxIndex + 1).firstOrNull(totalLine::matches)?.let(SkyBlockNumbers::parseGroupedLong)
            return total ?: expForLevel(tiers, tiers.size)
        }
        val targetIndex = lines.indexOfFirst(progressTo::matches).takeIf { it >= 0 } ?: return null
        val target = progressTo.matchEntire(lines[targetIndex])?.groupValues?.get(1) ?: return null
        val nextLevel = target.toIntOrNull() ?: SkyBlockNumbers.parseRomanNumeral(target) ?: return null
        val progress = lines.drop(targetIndex + 1).firstNotNullOfOrNull { progressBar.matchEntire(it)?.groupValues?.get(1) }
            ?.let(SkyBlockNumbers::parseCompactNumber)?.toLong() ?: return null
        return expForLevel(tiers, nextLevel - 1) + progress
    }

    fun chatGain(raw: String): Long? =
        chatGain.matchEntire(stripFormatting(raw).trimEnd())?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedLong)?.takeIf { it > 0 }

    private fun clean(raw: String) = stripFormatting(raw).trim()
}
