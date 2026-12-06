package dev.gsm.features.general

import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FormattedText
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.Style
import java.util.Optional

internal class StyledLine private constructor(private val chars: StringBuilder, private val styles: MutableList<Style>) {
    val text: String get() = chars.toString()

    fun styleAt(index: Int): Style = styles[index]

    fun restyle(range: IntRange, transform: (Style) -> Style) {
        for (index in range) styles[index] = transform(styles[index])
    }

    fun replace(range: IntRange, replacement: String) {
        val style = styles[range.first]
        chars.replace(range.first, range.last + 1, replacement)
        styles.subList(range.first, range.last + 1).clear()
        styles.addAll(range.first, List(replacement.length) { style })
    }

    fun toComponent(): Component = slice(chars.indices)

    fun slice(range: IntRange): Component {
        val root = Component.empty()
        var start = range.first
        while (start <= range.last) {
            var end = start + 1
            while (end <= range.last && styles[end] == styles[start]) end++
            root.append(segment(start, end))
            start = end
        }
        return root
    }

    private fun segment(start: Int, end: Int): MutableComponent =
        Component.literal(chars.substring(start, end)).setStyle(styles[start])

    companion object {
        fun of(component: Component): StyledLine {
            val chars = StringBuilder()
            val styles = mutableListOf<Style>()
            component.visit(FormattedText.StyledContentConsumer<Unit> { style, content ->
                appendLegacy(content, style, chars, styles)
                Optional.empty()
            }, Style.EMPTY)
            return StyledLine(chars, styles)
        }

        private fun appendLegacy(content: String, base: Style, chars: StringBuilder, styles: MutableList<Style>) {
            var style = base
            var index = 0
            while (index < content.length) {
                val char = content[index]
                if (char == LEGACY_PREFIX) {
                    if (index + 1 >= content.length) return
                    val format = ChatFormatting.getByCode(content[index + 1])
                    if (format != null) style = if (format == ChatFormatting.RESET) base else style.applyLegacyFormat(format)
                    index += 2
                    continue
                }
                chars.append(char)
                styles += style
                index++
            }
        }

        private const val LEGACY_PREFIX = '§'
    }
}
