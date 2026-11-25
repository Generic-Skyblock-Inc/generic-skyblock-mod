package dev.gsm.util

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.pow

object SkyBlockCalculator {
    private data class Scale(val exponent: Int, val suffix: Char)

    private val scales = listOf(Scale(12, 't'), Scale(9, 'b'), Scale(6, 'm'), Scale(3, 'k'))
    private const val STACK_SIZE = 64.0
    private val number = Regex("""(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\.[0-9]*)?|\.[0-9]+""")
    private const val MAX_DEPTH = 128

    fun evaluate(expression: String): Result<Double> = try {
        Result.success(Parser(expression).parse())
    } catch (error: CalculationException) {
        Result.failure(error)
    }

    fun formatResult(value: Double): String {
        require(value.isFinite())
        val exact = BigDecimal.valueOf(value).stripTrailingZeros()
        val formatted = NumberFormat.getNumberInstance(Locale.US).apply {
            maximumFractionDigits = exact.scale().coerceAtLeast(0)
        }.format(exact)
        val scale = scales.firstOrNull { exact.abs() >= BigDecimal.ONE.movePointRight(it.exponent) } ?: return formatted
        val compact = exact.movePointLeft(scale.exponent).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros()
        return "$formatted (${compact.toPlainString()}${scale.suffix})"
    }

    private class CalculationException(message: String) : IllegalArgumentException(message)

    private class Parser(private val input: String) {
        private var position = 0

        fun parse(): Double {
            val result = expression(0)
            if (peek() != null) syntax("unexpected '${peek()}'")
            return result
        }

        private fun expression(depth: Int): Double {
            var result = product(depth)
            while (true) {
                result = when (peek()) {
                    '+' -> checked(result + consume { product(depth) })
                    '-' -> checked(result - consume { product(depth) })
                    else -> return result
                }
            }
        }

        private fun product(depth: Int): Double {
            var result = unary(depth)
            while (true) {
                val operator = peek()
                if (operator != '*' && operator != '/' && operator != '%') return result
                position++
                val operand = unary(depth)
                if (operator != '*' && operand == 0.0) {
                    throw CalculationException(if (operator == '/') "Division by zero" else "Modulo by zero")
                }
                result = checked(when (operator) {
                    '*' -> result * operand
                    '/' -> result / operand
                    else -> result % operand
                })
            }
        }

        private fun unary(depth: Int): Double {
            if (depth >= MAX_DEPTH) throw CalculationException("Expression is nested too deeply")
            return when (peek()) {
                '-' -> -consume { unary(depth + 1) }
                '+' -> consume { unary(depth + 1) }
                else -> {
                    val base = primary(depth)
                    if (peek() == '^') checked(base.pow(consume { unary(depth + 1) })) else base
                }
            }
        }

        private fun primary(depth: Int): Double {
            if (peek() == '(') {
                position++
                val value = expression(depth + 1)
                if (peek() != ')') syntax("expected ')'")
                position++
                return value
            }
            val match = number.matchAt(input, position) ?: syntax("expected a number or '('")
            position += match.value.length
            val suffix = input.getOrNull(position)?.lowercaseChar()
            return when (suffix) {
                'k', 'm', 'b', 't' -> {
                    position++
                    SkyBlockNumbers.parseCompactNumber(match.value + suffix) ?: numericRangeError()
                }
                's' -> {
                    position++
                    checked(readNumber(match.value) * STACK_SIZE)
                }
                else -> readNumber(match.value)
            }
        }

        private fun readNumber(text: String): Double =
            SkyBlockNumbers.parseGroupedDouble(text) ?: numericRangeError()

        private fun peek(): Char? {
            while (input.getOrNull(position)?.isWhitespace() == true) position++
            return input.getOrNull(position)
        }

        private inline fun consume(operand: () -> Double): Double {
            position++
            return operand()
        }

        private fun checked(value: Double): Double = when {
            value.isNaN() -> throw CalculationException("Result is undefined")
            !value.isFinite() -> numericRangeError()
            else -> value
        }

        private fun numericRangeError(): Nothing =
            throw CalculationException("Result is outside the supported numeric range")

        private fun syntax(message: String): Nothing =
            throw CalculationException("Syntax error at position ${position + 1}: $message")
    }
}
