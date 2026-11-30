package dev.gsm.util

import net.minecraft.ChatFormatting

object ChatMessageFormat {
    enum class Kind(val color: ChatFormatting) {
        TOPIC(ChatFormatting.GRAY),
        TEXT(ChatFormatting.WHITE),
        VALUE(ChatFormatting.YELLOW),
    }

    data class Span(val text: String, val kind: Kind)

    private val topic = Regex("""^(\p{L}[\p{L}']*(?: \p{L}[\p{L}']*){0,2}): """)
    private val highlight = Regex("""(?<![\p{L}\d_.])[+-]?\d+(?:[,.]\d+)*(?:ms|[kKmMbBshx%])?(?![\p{L}\d_]|[,.]\d)""")

    fun spans(text: String): List<Span> {
        val spans = mutableListOf<Span>()
        var start = 0
        topic.find(text)?.let {
            spans += Span(it.value, Kind.TOPIC)
            start = it.range.last + 1
        }
        for (match in highlight.findAll(text, start)) {
            if (match.range.first > start) spans += Span(text.substring(start, match.range.first), Kind.TEXT)
            spans += Span(match.value, Kind.VALUE)
            start = match.range.last + 1
        }
        if (start < text.length) spans += Span(text.substring(start), Kind.TEXT)
        return spans
    }

    fun coords(x: Int, y: Int, z: Int): String = "$x $y $z"
}
