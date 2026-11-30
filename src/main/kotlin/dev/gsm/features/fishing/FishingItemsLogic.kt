package dev.gsm.features.fishing

import dev.gsm.util.stripFormatting
import kotlin.math.floor

internal object FishingSlotText {
    private val bottleCapacity = mapOf(
        "Empty Thunder in a Bottle" to 50_000.0,
        "Thunder in a Bottle" to 50_000.0,
        "Empty Storm Bottle" to 500_000.0,
        "Empty Hurricane Bottle" to 5_000_000.0,
    )
    private const val MOBY_DUCK = "Moby-Duck"
    private const val MOBY_DUCK_SECONDS = 300.0 * 60 * 60
    private val rodPart = Regex("""^[ථꨃ࿉] (Hook NONE|Line NONE|Sinker NONE|.+ Hook|.+ Line|.+ Sinker)$""")
    private const val NONE_SUFFIX = " NONE"
    const val CHARGE_KEY = "thunder_charge"
    const val MOBY_DUCK_KEY = "seconds_held"

    fun isBottle(name: String): Boolean = clean(name) in bottleCapacity

    fun bottlePercent(name: String, charge: Double): Int? {
        val capacity = bottleCapacity[clean(name)] ?: return null
        return percent(charge / capacity)
    }

    fun isMobyDuck(name: String): Boolean = clean(name) == MOBY_DUCK

    fun mobyDuckPercent(secondsHeld: Double): Int = percent(secondsHeld / MOBY_DUCK_SECONDS)

    fun rodPartName(loreLine: String): String? =
        rodPart.matchEntire(clean(loreLine))?.groupValues?.get(1)?.takeUnless { it.endsWith(NONE_SUFFIX) }

    fun abbreviate(partName: String): String =
        partName.split(' ').filter(String::isNotBlank).joinToString("") { it.first().uppercase() }

    private fun percent(fraction: Double): Int = floor(fraction * 100).toInt().coerceIn(0, 100)

    private fun clean(raw: String) = stripFormatting(raw).trim()
}

internal object FishingItemFlags {
    const val KAT_MENU = "Pet Sitter"
    const val KAT_PET_SLOT = 13
    const val KAT_CONFIRM_SLOT = 22
    private const val WRONG_KAT_PET = "MEGALODON;3"
    private const val ENCHANTED_BOOK = "Enchanted Book"
    private const val ANVIL_HINT = "Combinable in Anvil"

    fun trashBookNames(setting: String): Set<String> =
        setting.split(',').map { it.trim().lowercase() }.filter(String::isNotEmpty).toSet()

    fun isTrashBook(name: String, lore: List<String>, trash: Set<String>): Boolean {
        if (trash.isEmpty() || stripFormatting(name).trim() != ENCHANTED_BOOK) return false
        val book = lore.map { stripFormatting(it).trim() }.firstOrNull { it.isNotEmpty() && ANVIL_HINT !in it } ?: return false
        return book.lowercase() in trash
    }

    fun isWrongKatPet(marketId: String?): Boolean = marketId == WRONG_KAT_PET
}
