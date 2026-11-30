package dev.gsm.features.economy

import dev.gsm.core.repo.NeuIngredient
import dev.gsm.util.stripFormatting

internal object MinionHelperLogic {
    data class Minion(val type: String, val tier: Int) {
        val id: String get() = itemId(type, tier)
        val next: Minion get() = Minion(type, tier + 1)
    }

    private const val ACTIONS_PER_ITEM = 2
    private val menuTitle = Regex(".+ Minion ([IVX]+)")
    private val generatorId = Regex("([A-Z0-9_]+)_GENERATOR_(\\d+)")
    private val actionLine = Regex("Time Between Actions: ([0-9]+(?:\\.[0-9]+)?)s")

    fun itemId(type: String, tier: Int): String = "${type}_GENERATOR_$tier"

    fun isMinionMenu(title: String): Boolean = menuTitle.matches(stripFormatting(title).trim())

    fun minion(id: String?): Minion? {
        val match = generatorId.matchEntire(id ?: return null) ?: return null
        val tier = match.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
        return Minion(match.groupValues[1], tier)
    }

    fun secondsBetweenActions(lore: List<String>): Double? = lore.firstNotNullOfOrNull { line ->
        actionLine.matchEntire(stripFormatting(line).trim())?.groupValues?.get(1)?.toDoubleOrNull()
    }?.takeIf { it > 0.0 && it.isFinite() }

    fun baseDrop(tierOneInputs: List<NeuIngredient>): String? =
        tierOneInputs.filterNot { it.isCoins || generatorId.matches(it.id) }.maxByOrNull { it.count }?.id

    fun itemsPerHour(secondsBetweenActions: Double): Double = 3600.0 / (ACTIONS_PER_ITEM * secondsBetweenActions)

    fun upgradeCost(inputs: List<NeuIngredient>, price: (String) -> Double?): Double? {
        var total = 0.0
        for (ingredient in inputs) {
            total += when {
                ingredient.isCoins -> ingredient.count
                generatorId.matches(ingredient.id) -> 0.0
                else -> (price(ingredient.id) ?: return null) * ingredient.count
            }
        }
        return total
    }

    fun hasNextTier(minion: Minion, maxTier: Int?, exists: (String) -> Boolean): Boolean =
        (maxTier == null || minion.tier < maxTier) && exists(minion.next.id)
}
