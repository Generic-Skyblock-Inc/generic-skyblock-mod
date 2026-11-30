package dev.gsm.features.dungeons.run

import dev.gsm.util.stripFormatting

internal data class BreakerCharges(val current: Int, val max: Int) {
    val full: Boolean get() = current >= max

    val secondsToFull: Int get() = ((max - current).coerceAtLeast(0) + REGEN_PER_SECOND - 1) / REGEN_PER_SECOND

    companion object {
        const val ITEM_ID = "DUNGEONBREAKER"
        private const val REGEN_PER_SECOND = 2
        private val charges = Regex("""Charges: (\d+)/(\d+)⸕""")

        fun parse(lore: List<String>): BreakerCharges? = lore.firstNotNullOfOrNull { line ->
            val (current, max) = charges.find(stripFormatting(line))?.destructured ?: return@firstNotNullOfOrNull null
            val currentCharges = current.toIntOrNull() ?: return@firstNotNullOfOrNull null
            val maxCharges = max.toIntOrNull() ?: return@firstNotNullOfOrNull null
            BreakerCharges(currentCharges, maxCharges).takeIf { it.max > 0 }
        }
    }
}
