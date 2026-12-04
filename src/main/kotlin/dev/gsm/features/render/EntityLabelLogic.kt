package dev.gsm.features.render

import dev.gsm.util.SkyBlockNumbers
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.Style
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Optional
import kotlin.math.roundToInt

internal class StyledText private constructor(val text: String, private val styles: List<Style>) {
    fun styleAt(index: Int): Style = styles[index]

    fun slice(start: Int, end: Int): MutableComponent {
        val result = Component.empty()
        var runStart = start
        while (runStart < end) {
            val style = styles[runStart]
            var runEnd = runStart + 1
            while (runEnd < end && styles[runEnd] == style) runEnd++
            result.append(Component.literal(text.substring(runStart, runEnd)).setStyle(style))
            runStart = runEnd
        }
        return result
    }

    companion object {
        fun of(component: Component): StyledText {
            val text = StringBuilder()
            val styles = ArrayList<Style>()
            component.visit<Unit>({ style, content ->
                text.append(content)
                repeat(content.length) { styles.add(style) }
                Optional.empty()
            }, Style.EMPTY)
            return StyledText(text.toString(), styles)
        }
    }
}

internal object CompactDamageLogic {
    private val damage = Regex("""([✧✯]?)(\d{1,3}(?:,\d{3})+|\d+)([✧✯]?)([⚔+✧❤♞☄✷ﬗ✯]*)""")
    private val units = arrayOf("k", "M", "B", "T", "Q")
    private val thousand = BigDecimal.valueOf(1_000)

    fun compact(name: Component, precision: Int): Component? {
        val styled = StyledText.of(name)
        val match = damage.matchEntire(styled.text) ?: return null
        val critStart = match.groups[1]!!
        val digits = match.groups[2]!!
        val critEnd = match.groups[3]!!
        val modifier = match.groups[4]!!
        val amount = SkyBlockNumbers.parseGroupedLong(digits.value) ?: return null
        if (amount < 1_000) return null
        val short = format(amount, precision)
        val result = Component.empty()
        if (critStart.value.isNotEmpty() || critEnd.value.isNotEmpty()) {
            val coreEnd = critEnd.range.last + 1
            appendGradient(result, styled, 0, coreEnd, critStart.value + short + critEnd.value)
        } else {
            result.append(Component.literal(short).setStyle(styled.styleAt(digits.range.first)))
        }
        if (modifier.value.isNotEmpty()) result.append(styled.slice(modifier.range.first, modifier.range.last + 1))
        return result
    }

    fun format(amount: Long, precision: Int): String {
        require(precision >= 1)
        if (amount < 1_000) return amount.toString()
        val rounded = BigDecimal.valueOf(amount).round(MathContext(precision, RoundingMode.HALF_UP))
        var unit = -1
        var scaled = rounded
        while (scaled >= thousand && unit < units.lastIndex) {
            scaled = scaled.movePointLeft(3)
            unit++
        }
        return scaled.stripTrailingZeros().toPlainString() + units[unit]
    }

    private fun appendGradient(result: MutableComponent, source: StyledText, start: Int, end: Int, text: String) {
        val sourceLast = end - start - 1
        val targetLast = text.length - 1
        var runStart = 0
        var runStyle = source.styleAt(start)
        for (index in 1..text.length) {
            val style = if (index < text.length) {
                val mapped = if (targetLast == 0) 0 else (index.toDouble() * sourceLast / targetLast).roundToInt()
                source.styleAt(start + mapped)
            } else null
            if (style != runStyle) {
                result.append(Component.literal(text.substring(runStart, index)).setStyle(runStyle))
                runStart = index
                if (style != null) runStyle = style
            }
        }
    }
}

internal object HealthBarLogic {
    data class Health(val current: Double, val max: Double, val start: Int, val end: Int) {
        val fraction: Double get() = (current / max).coerceIn(0.0, 1.0)
    }

    private val health = Regex("""(\d[\d,]*(?:\.\d+)?[kKmMbBtT]?)/(\d[\d,]*(?:\.\d+)?[kKmMbBtT]?)❤""")
    private const val SEGMENT = "|"
    private const val EMPTY_COLOR = 0x555555
    private const val LOW_COLOR = 0xFF5555
    private const val MID_COLOR = 0xFFFF55
    private const val HIGH_COLOR = 0x55FF55

    fun parse(text: String): Health? {
        val match = health.find(text) ?: return null
        val current = SkyBlockNumbers.parseCompactNumber(match.groupValues[1]) ?: return null
        val max = SkyBlockNumbers.parseCompactNumber(match.groupValues[2]) ?: return null
        if (max <= 0.0) return null
        return Health(current, max, match.range.first, match.range.last + 1)
    }

    fun withBar(name: Component, segments: Int, keepNumbers: Boolean, skipFullHealth: Boolean = false): Component? {
        val styled = StyledText.of(name)
        val parsed = parse(styled.text) ?: return null
        if (skipFullHealth && parsed.current >= parsed.max) return null
        val text = styled.text
        var prefixEnd = if (keepNumbers) parsed.end else parsed.start
        if (!keepNumbers) while (prefixEnd > 0 && text[prefixEnd - 1] == ' ') prefixEnd--
        val result = styled.slice(0, prefixEnd)
        if (prefixEnd > 0) result.append(" ")
        result.append(bar(parsed, segments))
        if (parsed.end < text.length) result.append(styled.slice(parsed.end, text.length))
        return result
    }

    fun filledSegments(health: Health, segments: Int): Int {
        val filled = (health.fraction * segments).roundToInt()
        return if (filled == 0 && health.current > 0.0) 1 else filled
    }

    fun color(fraction: Double): Int = if (fraction < 0.5) mix(LOW_COLOR, MID_COLOR, fraction * 2)
    else mix(MID_COLOR, HIGH_COLOR, (fraction - 0.5) * 2)

    private fun bar(health: Health, segments: Int): Component {
        val filled = filledSegments(health, segments)
        val bold = Style.EMPTY.withBold(true)
        val bar = Component.empty()
        if (filled > 0) bar.append(Component.literal(SEGMENT.repeat(filled)).setStyle(bold.withColor(color(health.fraction))))
        if (filled < segments) bar.append(Component.literal(SEGMENT.repeat(segments - filled)).setStyle(bold.withColor(EMPTY_COLOR)))
        return bar
    }

    private fun mix(from: Int, to: Int, amount: Double): Int {
        fun channel(shift: Int): Int {
            val a = (from shr shift) and 0xFF
            val b = (to shr shift) and 0xFF
            return (a + (b - a) * amount).roundToInt().coerceIn(0, 255) shl shift
        }
        return channel(16) or channel(8) or channel(0)
    }
}
