package dev.gsm.features.general

import dev.gsm.core.repo.NeuPetLeveling
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale

internal object PetExtrasLogic {
    @Serializable
    data class PetInfo(
        val type: String,
        val tier: String,
        val exp: Double = 0.0,
        val candyUsed: Int = 0,
        val heldItem: String? = null,
    )

    data class Progress(val level: Int, val maxLevel: Int, val exp: Double, val expIntoLevel: Double, val expForLevel: Long?, val expForMax: Long) {
        val isMax: Boolean get() = expForLevel == null
    }

    data class HeldItem(val name: String, val value: Double)

    const val MAX_CANDY = 10
    private const val DEFAULT_MAX_LEVEL = 100
    private const val DESPAWN_LINE = "Click to despawn!"
    private val rarityIndex = mapOf(
        "COMMON" to 0,
        "UNCOMMON" to 1,
        "RARE" to 2,
        "EPIC" to 3,
        "LEGENDARY" to 4,
        "MYTHIC" to 5,
    )
    private val json = Json { ignoreUnknownKeys = true }
    const val PETS_MENU_TITLE = """(?:\(\d+/\d+\) )?Pets(?:: ".*")?(?: \(\d+/\d+\))?"""
    private val petsMenu = Regex(PETS_MENU_TITLE)

    fun readPetInfo(text: String): PetInfo? = try {
        json.decodeFromString<PetInfo>(text).takeIf { it.type.isNotBlank() && it.exp.isFinite() && it.exp >= 0.0 }
    } catch (_: IllegalArgumentException) {
        null
    }

    fun isPetsMenu(title: String): Boolean = petsMenu.matches(stripFormatting(title).trim())

    fun isActivePet(lore: List<String>): Boolean = lore.any { stripFormatting(it).trim() == DESPAWN_LINE }

    fun progress(leveling: NeuPetLeveling, type: String, tier: String, exp: Double): Progress? {
        val offset = leveling.rarityOffset[tier.uppercase()] ?: return null
        val levelCap = leveling.maxLevels[type] ?: DEFAULT_MAX_LEVEL
        val table = (leveling.levels.drop(offset).take(DEFAULT_MAX_LEVEL - 1) + leveling.extraLevels[type].orEmpty()).take(levelCap - 1)
        if (table.isEmpty()) return null
        val maxLevel = table.size + 1
        val expForMax = table.sum()
        var remaining = exp
        for ((index, needed) in table.withIndex()) {
            if (remaining < needed) return Progress(index + 1, maxLevel, exp, remaining, needed, expForMax)
            remaining -= needed
        }
        return Progress(maxLevel, maxLevel, exp, remaining, null, expForMax)
    }

    fun georgePrice(prices: Map<String, Double>, type: String, tier: String): Double? {
        val index = rarityIndex[tier.uppercase(Locale.ROOT)] ?: return null
        return prices["${type.uppercase(Locale.ROOT)};$index"]?.takeIf { it.isFinite() && it > 0.0 }
    }

    fun tooltipLines(
        progress: Progress?,
        candyUsed: Int,
        heldItem: HeldItem?,
        georgePrice: Double? = null,
    ): List<String> = buildList {
        if (progress != null && !progress.isMax) {
            val toNext = (progress.expForLevel ?: 0) - progress.expIntoLevel
            add("exp to lvl ${progress.level + 1}: ${formatCoins(toNext)}")
            val toMax = (progress.expForMax - progress.exp).coerceAtLeast(0.0)
            val percent = (progress.exp / progress.expForMax * 100).coerceIn(0.0, 100.0)
            add("exp to lvl ${progress.maxLevel}: ${formatCoins(toMax)} (${"%.1f".format(Locale.US, percent)}%)")
        }
        if (candyUsed > 0) add("pet candy: $candyUsed/$MAX_CANDY")
        if (heldItem != null) add("pet item: ${heldItem.name} ${formatCoins(heldItem.value)}")
        if (georgePrice != null) add("george sell: ${formatCoins(georgePrice)}")
    }
}
