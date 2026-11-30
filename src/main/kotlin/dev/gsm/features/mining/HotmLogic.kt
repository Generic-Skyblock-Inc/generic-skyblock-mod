package dev.gsm.features.mining

import dev.gsm.features.mining.MiningSuiteLogic.Powder
import dev.gsm.util.stripFormatting
import kotlin.math.pow

internal object HotmLogic {
    data class Perk(val maxLevel: Int, val powder: Powder, val exponent: Double, val levelOffset: Double = 1.0) {
        fun costFor(level: Int): Long = (level + levelOffset).pow(exponent).toLong()

        fun spentAt(level: Int): Long = (2..level.coerceAtMost(maxLevel)).sumOf(::costFor)

        fun costToMax(level: Int): Long = ((level + 1).coerceAtLeast(2)..maxLevel).sumOf(::costFor)
    }

    enum class PerkState { ENABLED, DISABLED, LOCKED, UNLOCKABLE }

    data class Slot(val state: PerkState?, val level: Int?, val maxLevel: Int?)

    const val MENU_TITLE = "Heart of the Mountain"

    val perks: Map<String, Perk> = mapOf(
        "Mining Speed" to Perk(50, Powder.MITHRIL, 3.0),
        "Mining Fortune" to Perk(50, Powder.MITHRIL, 3.05),
        "Titanium Insanium" to Perk(50, Powder.MITHRIL, 3.1),
        "Luck of the Cave" to Perk(45, Powder.MITHRIL, 3.07),
        "Efficient Miner" to Perk(100, Powder.MITHRIL, 2.6),
        "Quick Forge" to Perk(20, Powder.MITHRIL, 3.2),
        "Old-School" to Perk(20, Powder.GEMSTONE, 4.0),
        "Professional" to Perk(140, Powder.GEMSTONE, 2.3),
        "Mole" to Perk(200, Powder.GEMSTONE, 2.17883),
        "Gem Lover" to Perk(20, Powder.GEMSTONE, 4.0),
        "Seasoned Mineman" to Perk(100, Powder.GEMSTONE, 2.3),
        "Fortunate Mineman" to Perk(50, Powder.GEMSTONE, 3.2),
        "Blockhead" to Perk(20, Powder.GEMSTONE, 4.0),
        "Keep It Cool" to Perk(50, Powder.GEMSTONE, 3.07),
        "Lonesome Miner" to Perk(45, Powder.GEMSTONE, 3.07),
        "Great Explorer" to Perk(20, Powder.GEMSTONE, 4.0),
        "Powder Buff" to Perk(50, Powder.GEMSTONE, 3.2),
        "Speedy Mineman" to Perk(50, Powder.GEMSTONE, 3.2),
        "Subterranean Fisher" to Perk(40, Powder.GEMSTONE, 3.07),
        "No Stone Unturned" to Perk(50, Powder.GLACITE, 3.05),
        "Strong Arm" to Perk(100, Powder.GLACITE, 2.3),
        "Steady Hand" to Perk(100, Powder.GLACITE, 2.6),
        "Warm Heart" to Perk(50, Powder.GLACITE, 3.1),
        "Surveyor" to Perk(20, Powder.GLACITE, 4.0),
        "Metal Head" to Perk(20, Powder.GLACITE, 4.0),
        "Rags to Riches" to Perk(50, Powder.GLACITE, 3.05),
        "Eager Adventurer" to Perk(100, Powder.GLACITE, 2.3),
        "Crystalline" to Perk(50, Powder.GLACITE, 3.3),
        "Gifts from the Departed" to Perk(100, Powder.GLACITE, 2.45),
        "Mining Master" to Perk(10, Powder.GLACITE, 5.0, levelOffset = 7.0),
        "Dead Man's Chest" to Perk(50, Powder.GLACITE, 3.2),
        "Vanguard Seeker" to Perk(50, Powder.GLACITE, 3.1),
    )

    private val levelLine = Regex("""Level (\d+)(?:/(\d+))?.*""")
    private val tokensLine = Regex("""Token of the Mountain: (\d+)""")
    private val enabledLines = setOf("ENABLED", "SELECTED")
    private val disabledLines = setOf("DISABLED", "Click to select!")
    private val lockedLine = Regex("""Requires.*|.*Mountain!""")
    private const val UNLOCK_LINE = "Click to unlock!"

    fun perk(name: String): Perk? = perks[clean(name).replace('’', '\'')]

    fun slot(lore: List<String>): Slot {
        val lines = lore.map(::clean)
        val level = lines.firstNotNullOfOrNull(levelLine::matchEntire)
        val state = when {
            lines.any { it in enabledLines } -> PerkState.ENABLED
            lines.any { it in disabledLines } -> PerkState.DISABLED
            UNLOCK_LINE in lines -> PerkState.UNLOCKABLE
            lines.any(lockedLine::matches) -> PerkState.LOCKED
            else -> null
        }
        return Slot(state, level?.groupValues?.get(1)?.toIntOrNull(), level?.groupValues?.get(2)?.toIntOrNull())
    }

    fun tokens(lore: List<String>): Int? =
        lore.firstNotNullOfOrNull { tokensLine.matchEntire(clean(it))?.groupValues?.get(1)?.toIntOrNull() }

    private fun clean(raw: String) = stripFormatting(raw).trim()
}
