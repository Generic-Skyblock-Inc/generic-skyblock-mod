package dev.gsm.features.economy

import dev.gsm.util.stripFormatting

internal object AnvilHelperLogic {
    const val LEFT_SLOT = 29
    const val RIGHT_SLOT = 33
    const val RESULT_SLOT = 13

    enum class Outcome { UPGRADE, MERGE, NO_CHANGE }

    data class Combination(val result: Map<String, Int>, val outcome: Outcome)

    data class Worth(val inputs: Double, val result: Double) {
        val profit: Double get() = result - inputs
    }

    data class Book(val name: String, val level: Int)

    fun isAnvil(title: String): Boolean = stripFormatting(title).trim() == "Anvil"

    fun combine(left: Map<String, Int>, right: Map<String, Int>): Combination {
        val result = LinkedHashMap(left)
        var upgraded = false
        var changed = false
        for ((name, level) in right) {
            val current = result[name]
            when {
                current == null || level > current -> {
                    result[name] = level
                    changed = true
                }
                current == level && level < Int.MAX_VALUE -> {
                    result[name] = level + 1
                    upgraded = true
                }
            }
        }
        val outcome = when {
            upgraded -> Outcome.UPGRADE
            changed -> Outcome.MERGE
            else -> Outcome.NO_CHANGE
        }
        return Combination(result, outcome)
    }

    fun bookId(name: String, level: Int): String = "ENCHANTMENT_${name.uppercase()}_$level"

    fun bookValue(enchantments: Map<String, Int>, price: (String) -> Double?): Double? {
        if (enchantments.isEmpty()) return null
        var total = 0.0
        for ((name, level) in enchantments) total += price(bookId(name, level))?.let(EconomyPrices::positivePrice) ?: return null
        return total.takeIf(Double::isFinite)
    }

    fun worth(left: Map<String, Int>, right: Map<String, Int>, price: (String) -> Double?): Worth? {
        val combination = combine(left, right)
        if (combination.outcome == Outcome.NO_CHANGE) return null
        val inputs = (bookValue(left, price) ?: return null) + (bookValue(right, price) ?: return null)
        val result = bookValue(combination.result, price) ?: return null
        return Worth(inputs, result).takeIf { inputs.isFinite() }
    }

    fun singleBook(enchantments: Map<String, Int>): Book? =
        enchantments.entries.singleOrNull()?.let { (name, level) -> Book(name, level) }

    fun duplicateBooks(books: List<Book?>): Set<Book> =
        books.filterNotNull().groupingBy { it }.eachCount().filterValues { it >= 2 }.keys
}
