package dev.gsm.features.foraging

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal object HuntingLogic {
    val huntingBoxTitle = Regex("""^(?:\(\d+/\d+\) )?Hunting Box$""")
    val attributeMenuTitle = Regex("""^(?:\(\d+/\d+\) )?Attribute Menu$""")
    private val owned = Regex("""Owned: ([\d,]+) Shards?""")
    private val syphon = Regex("""Syphon (\d+) more to level up!""")

    enum class ShardStatus { READY, NEEDS_UNLOCK }

    fun shardStatus(lore: List<String>): ShardStatus? {
        val plain = lore.map { stripFormatting(it).trim() }
        val ownedIndex = plain.indexOfFirst(owned::matches)
        if (ownedIndex < 0) return null
        val ownedCount = owned.find(plain[ownedIndex])?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull() ?: return null
        val needed = plain.getOrNull(ownedIndex + 1)?.let(syphon::matchEntire)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        if (ownedCount < needed) return null
        return if (plain.last().startsWith("Requires")) ShardStatus.NEEDS_UNLOCK else ShardStatus.READY
    }

    const val MAX_ATTRIBUTE_LEVEL = 10

    fun attributeLevel(name: String): Int? {
        val last = stripFormatting(name).trim().substringAfterLast(' ')
        if (last.isEmpty()) return null
        return SkyBlockNumbers.parseRomanNumeral(last)?.takeIf { it in 1..MAX_ATTRIBUTE_LEVEL }
    }

    const val LASSO_BAR_NAME = "                    "
    private const val LASSO_BAR_LENGTH = 20

    fun lassoReelThreshold(itemId: String?): Int = when (itemId) {
        "ABYSMAL_LASSO" -> 2
        "VINERIP_LASSO", "ENTANGLER_LASSO" -> 3
        "EVERSTRETCH_LASSO" -> 4
        else -> 0
    }

    fun lassoPercent(filledLength: Int, reelThreshold: Int): Int {
        val span = (LASSO_BAR_LENGTH - reelThreshold).coerceAtLeast(1)
        return ((filledLength - reelThreshold) * 100 / span).coerceIn(0, 100)
    }
}
