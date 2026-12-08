package dev.gsm.features.inventory

import dev.gsm.util.stripFormatting

internal object FancyCraftingTableLogic {
    const val ROWS = 6
    const val RESULT_SLOT = 23
    val GRID_SLOTS = listOf(10, 11, 12, 19, 20, 21, 28, 29, 30)
    val QUICK_CRAFT_SLOTS = listOf(16, 25, 34)
    private const val TITLE = "Craft Item"
    private const val QUICK_CRAFT_PLACEHOLDER = "Quick Crafting Slot"
    private const val RECIPE_BOOK = "Recipe Book"
    private val layoutSlots = (GRID_SLOTS + QUICK_CRAFT_SLOTS + RESULT_SLOT).toSet()

    fun isCraftingMenu(title: String, rows: Int): Boolean = rows == ROWS && stripFormatting(title).trim() == TITLE

    fun isQuickCraftPlaceholder(name: String): Boolean = stripFormatting(name).trim() == QUICK_CRAFT_PLACEHOLDER

    fun unavailable(slot: Int, empty: Boolean, barrier: Boolean, name: String): Boolean = when (slot) {
        RESULT_SLOT -> empty || barrier
        in QUICK_CRAFT_SLOTS -> empty || barrier || isQuickCraftPlaceholder(name)
        else -> false
    }

    fun isRecipeBook(name: String): Boolean = stripFormatting(name).contains(RECIPE_BOOK, ignoreCase = true)

    fun menuButtonSlots(names: List<String?>): List<Int> = names.indices.filter { slot ->
        val name = names[slot]
        slot !in layoutSlots && name != null && stripFormatting(name).isNotBlank()
    }
}

internal class CraftDistribution(val button: Int, val start: Int) {
    val slots = linkedSetOf(start)

    fun visit(slot: Int, carriedCount: Int) {
        if (slots.size < carriedCount) slots += slot
    }

    fun finish(eligible: (Int) -> Boolean, pickup: (Int) -> Unit, distribute: (List<Int>) -> Unit) {
        val destinations = slots.filter(eligible)
        if (destinations.size > 1) distribute(destinations)
        else if (start in destinations) pickup(start)
    }
}
