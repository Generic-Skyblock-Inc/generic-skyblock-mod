package dev.gsm.core.skyblock

import dev.gsm.util.SkyBlockNumbers

object CurrencyLines {
    val purseLine = Regex("""^(?:Purse|Piggy):\s*([\d,.]+)""")
    val bitsLine = Regex("""^Bits(?: Purse)?:\s*([\d,.]+)""")

    fun purse(line: String): Double? = purseLine.find(line)?.groupValues?.get(1)?.let(SkyBlockNumbers::parseGroupedDouble)

    fun bits(line: String): Long? {
        val number = bitsLine.find(line)?.groupValues?.get(1) ?: return null
        if (number.substringAfter('.', "").any { it != '0' }) return null
        return SkyBlockNumbers.parseGroupedLong(number.substringBefore('.'))
    }
}
