package dev.gsm.features.economy

import dev.gsm.util.SkyBlockCalculator
import dev.gsm.util.stripFormatting
import java.math.BigDecimal
import java.math.RoundingMode

internal object InputCalculatorLogic {
    sealed interface Preview {
        data class Value(val value: Double, val text: String) : Preview
        data class Invalid(val message: String) : Preview
    }

    private const val MIN_CARETS = 6
    private const val MAX_SIGN_INPUT = 15
    private const val PRICE_DECIMALS = 1
    private const val AMOUNT_NOISE_DECIMALS = 9
    private const val FLIPPING_MARKER = "^^Flipping^^"
    private const val EQUALS = "="
    private val plainInteger = Regex("""^\d+$""")

    fun isCalculatorSign(lines: List<String>): Boolean {
        val clean = lines.map { stripFormatting(it).trim() }
        val marker = clean.getOrNull(1) ?: return false
        val prompt = clean.getOrNull(2).orEmpty()
        val carets = marker.length >= MIN_CARETS && marker.all { it == '^' }
        if (!carets && marker != FLIPPING_MARKER) return false
        if (prompt.endsWith("your", ignoreCase = true) || prompt.endsWith("query", ignoreCase = true)) return false
        return clean.none { it.contains("Enter name", ignoreCase = true) }
    }

    fun isPriceInput(lines: List<String>): Boolean = lines.getOrNull(2)?.contains("price", ignoreCase = true) == true

    fun preview(input: String, requireEquals: Boolean = false): Preview? {
        val trimmed = expression(input, requireEquals) ?: return null
        if (trimmed.isEmpty() || plainInteger.matches(trimmed)) return null
        return SkyBlockCalculator.evaluate(trimmed).fold(
            { Preview.Value(it, SkyBlockCalculator.formatResult(it)) },
            { Preview.Invalid(it.message ?: "Invalid expression") },
        )
    }

    fun submission(input: String, priceInput: Boolean, requireEquals: Boolean = false): String? {
        val original = input.trim()
        val trimmed = expression(input, requireEquals) ?: return null
        if (plainInteger.matches(trimmed)) return trimmed.takeIf { it != original }
        if (trimmed.isEmpty()) return null
        val value = SkyBlockCalculator.evaluate(trimmed).getOrNull()?.takeIf { it > 0.0 } ?: return null
        val text = if (priceInput) {
            BigDecimal.valueOf(value).setScale(PRICE_DECIMALS, RoundingMode.HALF_UP).takeIf { it.signum() > 0 }
                ?.stripTrailingZeros()?.toPlainString() ?: return null
        } else {
            BigDecimal.valueOf(value).setScale(AMOUNT_NOISE_DECIMALS, RoundingMode.HALF_UP).setScale(0, RoundingMode.FLOOR)
                .takeIf { it.signum() > 0 }?.toPlainString() ?: return null
        }
        return text.takeIf { it.length <= MAX_SIGN_INPUT && it != original }
    }

    private fun expression(input: String, requireEquals: Boolean): String? {
        val trimmed = input.trim()
        if (requireEquals && !trimmed.startsWith(EQUALS)) return null
        return trimmed.removePrefix(EQUALS).trim()
    }
}
