package dev.gsm.util

import dev.gsm.core.data.MarketNames
import dev.gsm.core.skyblock.SkyBlockItemUtil

object SkyBlockNumbers {
    private val decimalNumber = Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)")
    private val groupedInteger = Regex("""[+-]?[0-9]{1,3}(?:(?:,\h*+|\h++)[0-9]{3})++""")
    private val romanDigits = arrayOf(
        "M" to 1000, "CM" to 900, "D" to 500, "CD" to 400,
        "C" to 100, "XC" to 90, "L" to 50, "XL" to 40,
        "X" to 10, "IX" to 9, "V" to 5, "IV" to 4, "I" to 1,
    )
    private val itemIdSeparators = Regex("[^A-Z0-9]+")
    private val orderPrefix = Regex("^(?:BUY|SELL)(?: ORDER| OFFER)?\\s+", RegexOption.IGNORE_CASE)
    private val petLevelPrefix = Regex("^\\[Lvl\\s+[0-9]+]\\s*", RegexOption.IGNORE_CASE)
    private val bookPrefix = Regex("^Enchanted\\s+Book(?:\\s*:\\s*|\\s+|(?=\\())", RegexOption.IGNORE_CASE)
    private val enchantmentName = Regex("(.+)\\s+([IVXLCDM]+|[0-9]+)", RegexOption.IGNORE_CASE)
    private val essenceName = Regex("(.+) Essence(?: x[0-9,]+)?", RegexOption.IGNORE_CASE)
    private val shardName = Regex("(?:Attribute )?(.+) Shard", RegexOption.IGNORE_CASE)
    private val gemstoneId = Regex("^((?:ROUGH|FLAWED|FINE|FLAWLESS|PERFECT)_[A-Z]+)_GEMSTONE$")
    private val marketIdsByNameId = mapOf(
        "POTATO" to "POTATO_ITEM",
        "POTATOES" to "POTATO",
        "CARROT" to "CARROT_ITEM",
        "MELON" to "MELON_BLOCK",
        "MELON_SLICE" to "MELON",
        "ENCHANTED_MELON" to "ENCHANTED_MELON_BLOCK",
        "ENCHANTED_MELON_SLICE" to "ENCHANTED_MELON",
        "SULPHUR" to "SULPHUR_ORE",
        "GUNPOWDER" to "SULPHUR",
        "SILEX" to "SIL_EX",
        "AMALGAMATED_CRIMSONITE" to "AMALGAMATED_CRIMSONITE_NEW",
        "LONG_GRASS" to "LONG_GRASS-1",
        "FLAMEBREAKER_HELMET" to "FLAME_BREAKER_HELMET",
        "FLAMEBREAKER_CHESTPLATE" to "FLAME_BREAKER_CHESTPLATE",
        "FLAMEBREAKER_LEGGINGS" to "FLAME_BREAKER_LEGGINGS",
        "FLAMEBREAKER_BOOTS" to "FLAME_BREAKER_BOOTS",
    )

    private val enchantmentIdsByName = mapOf("LOOTING" to "LOOTING_NEW")

    fun parseGroupedDouble(raw: String): Double? = ungroup(stripFormatting(raw).trim())?.let(::parseDecimal)

    fun parseGroupedLong(raw: String): Long? = ungroup(stripFormatting(raw).trim())?.toLongOrNull()

    fun parseGroupedInt(raw: String): Int? = ungroup(stripFormatting(raw).trim())?.toIntOrNull()

    fun parseCompactNumber(raw: String): Double? {
        val text = stripFormatting(raw).trim()
        val multiplier = when (text.lastOrNull()?.lowercaseChar()) {
            'k' -> 1_000.0
            'm' -> 1_000_000.0
            'b' -> 1_000_000_000.0
            't' -> 1_000_000_000_000.0
            else -> return ungroup(text)?.let(::parseDecimal)
        }
        return ungroup(text.dropLast(1).trimEnd())?.let(::parseDecimal)?.times(multiplier)?.takeIf(Double::isFinite)
    }

    fun parseRomanNumeral(raw: String): Int? {
        val text = stripFormatting(raw).trim()
        if (text.length !in 1..15 || text.any { it !in "MDCLXVImdclxvi" }) return null
        val roman = text.uppercase()
        var offset = 0
        var value = 0
        for ((digit, amount) in romanDigits) {
            while (roman.startsWith(digit, offset)) {
                value += amount
                offset += digit.length
            }
        }
        return value.takeIf { it in 1..3999 && offset == roman.length && toRomanNumeral(it) == roman }
    }

    fun toRomanNumeral(value: Int): String {
        require(value in 1..3999) { "Roman numeral value must be between 1 and 3999" }
        var remaining = value
        return buildString {
            for ((digit, amount) in romanDigits) {
                repeat(remaining / amount) { append(digit) }
                remaining %= amount
            }
        }
    }

    fun romanLevel(level: Int): String = if (level in 1..3999) toRomanNumeral(level) else level.toString()

    fun normalizeItemId(displayName: String): String = itemId(cleanItemName(displayName))

    fun candidateMarketIds(displayName: String): List<String> {
        val text = orderPrefix.replaceFirst(cleanItemName(displayName), "")
        val name = petLevelPrefix.replaceFirst(text, "").trim()
        val nameId = itemId(name)
        val derived = derivedMarketIds(name, nameId)
        val known = if (petLevelPrefix.containsMatchIn(text)) emptyList() else MarketNames.ids(nameId)
        return if (known.isEmpty()) derived else (known + derived).distinct()
    }

    private fun derivedMarketIds(name: String, nameId: String): List<String> {
        val id = marketIdsByNameId[nameId] ?: gemstoneId.replace(nameId, "$1_GEM")
        if (id.isEmpty()) return emptyList()

        val book = bookPrefix.find(name)
        val enchantmentText = book?.let { name.substring(it.range.last + 1).trim().removeSurrounding("(", ")").trim() } ?: name
        val enchantment = enchantmentName.matchEntire(enchantmentText)?.let { match ->
            val (enchantmentName, levelText) = match.destructured
            val level = levelText.toIntOrNull() ?: parseRomanNumeral(levelText)
            val enchantmentId = itemId(enchantmentName).let { enchantmentIdsByName[it] ?: it }
            if (level != null && level in 1..3999 && enchantmentId.isNotEmpty()) "ENCHANTMENT_${enchantmentId}_$level" else null
        }
        if (book != null && enchantment != null) return listOf(enchantment, id)

        val essence = essenceName.matchEntire(name)?.groupValues?.get(1)?.let(::itemId)
        if (!essence.isNullOrEmpty()) return listOf("ESSENCE_$essence", id)
        val shard = shardName.matchEntire(name)?.groupValues?.get(1)?.let(SkyBlockItemUtil::shardBazaarId)
        if (shard != null) return listOf(shard, id)
        return if (enchantment == null) listOf(id) else listOf(id, enchantment)
    }

    private fun ungroup(text: String): String? {
        if (',' !in text && text.none(Char::isWhitespace)) return text
        val integer = text.substringBefore('.')
        if (!groupedInteger.matches(integer)) return null
        return integer.filterNot { it == ',' || it.isWhitespace() } + text.substring(integer.length)
    }

    private fun parseDecimal(text: String): Double? =
        text.takeIf(decimalNumber::matches)?.toDoubleOrNull()?.takeIf(Double::isFinite)

    private fun cleanItemName(displayName: String): String = stripFormatting(displayName)
        .filterNot { it in "✪⚚➊➋➌➍➎" }
        .trim()

    private fun itemId(name: String): String =
        itemIdSeparators.replace(name.filterNot { it in "'‘’" }.uppercase(), "_").trim('_')
}
