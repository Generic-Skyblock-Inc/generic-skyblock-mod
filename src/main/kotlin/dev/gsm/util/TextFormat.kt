package dev.gsm.util

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

private val formatting = Regex("§.")
private val coinIntegers = ThreadLocal.withInitial {
    NumberFormat.getIntegerInstance(Locale.US).apply { roundingMode = RoundingMode.HALF_UP }
}
private val groupedIntegers = ThreadLocal.withInitial { NumberFormat.getIntegerInstance(Locale.US) }
private val groupedDecimals = ThreadLocal.withInitial { NumberFormat.getNumberInstance(Locale.US) }

fun formatInteger(value: Number): String = groupedIntegers.get().format(value)

fun formatDecimal(value: Number, maxFractionDigits: Int, minFractionDigits: Int = 0): String {
    val format = groupedDecimals.get()
    format.maximumFractionDigits = maxFractionDigits
    format.minimumFractionDigits = minFractionDigits
    return format.format(value)
}

fun formatCoins(amount: Double): String {
    if (!amount.isFinite()) return amount.toString()
    val magnitude = abs(amount)
    val (divisor, suffix, scale) = when {
        magnitude >= 999_950_000 -> Triple(1_000_000_000.0, "B", 2)
        magnitude >= 999_950 -> Triple(1_000_000.0, "M", 1)
        magnitude >= 10_000 -> Triple(1_000.0, "K", 1)
        else -> return coinIntegers.get().format(amount)
    }
    return BigDecimal.valueOf(amount / divisor).setScale(scale, RoundingMode.HALF_UP)
        .stripTrailingZeros().toPlainString() + suffix
}

fun stripFormatting(text: String): String = formatting.replace(text, "")

fun cleanText(text: String): String = stripFormatting(text).trim()

private val lowercasedRomanNumeral = Regex("""(?<= )(?=[ivx])x{0,3}(?:ix|iv|v?i{0,3})(?![\p{L}\d])""")

fun lowercaseKeepingNumerals(text: String): String =
    lowercasedRomanNumeral.replace(text.lowercase(Locale.ROOT)) { it.value.uppercase(Locale.ROOT) }

fun formatDuration(millis: Long): String {
    val totalSeconds = millis.coerceAtLeast(0) / 1000
    val minutes = (totalSeconds / 60).toString().padStart(2, '0')
    val seconds = (totalSeconds % 60).toString().padStart(2, '0')
    return "$minutes:$seconds"
}
