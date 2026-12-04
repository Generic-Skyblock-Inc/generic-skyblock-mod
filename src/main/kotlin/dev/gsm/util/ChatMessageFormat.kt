package dev.gsm.util

import net.minecraft.ChatFormatting

object ChatMessageFormat {
    enum class Tone { INFO, ERROR }

    enum class Kind(val color: ChatFormatting) {
        TOPIC(ChatFormatting.GRAY),
        TEXT(ChatFormatting.WHITE),
        ERROR(ChatFormatting.RED),
        VALUE(ChatFormatting.YELLOW),
        NAME(ChatFormatting.AQUA),
        COMMAND(ChatFormatting.GOLD),
        ACTION(ChatFormatting.GREEN),
    }

    data class Span(val text: String, val kind: Kind)

    private data class Highlight(val range: IntRange, val kind: Kind)

    private val topic = Regex("""^(\p{L}[\p{L}']+(?: \p{L}[\p{L}']*){0,2}): """)
    private const val NUMBER = """\d+(?:[,.]\d+)*(?::\d{2})*(?:ms|[kKmMbBdshx%])?"""
    private val value = Regex("""(?<![\p{L}\d_.#/])(?:#|x(?=\d))?[+-]?$NUMBER(?:[-/]$NUMBER)?(?![\p{L}\d_]|[,.:]\d)""")
    private val command = Regex("""(?<![\w/])/[a-z][a-z0-9_]*(?![\w/])""")
    private val action = Regex("""\bclick to [\p{L}' ]*\p{L}""")

    fun spans(text: String, tone: Tone = Tone.INFO, names: Collection<String> = emptyList()): List<Span> {
        val plain = if (tone == Tone.ERROR) Kind.ERROR else Kind.TEXT
        val nameHits = namePattern(names)?.findAll(text)?.map { Highlight(it.range, Kind.NAME) }?.toList().orEmpty()
        val spans = mutableListOf<Span>()
        var start = 0
        topic.find(text)?.takeIf { label -> nameHits.none { it.range.first <= label.range.last } }?.let {
            spans += Span(it.value, Kind.TOPIC)
            start = it.range.last + 1
        }
        for (hit in highlights(text, start, nameHits)) {
            if (hit.range.first > start) spans += Span(text.substring(start, hit.range.first), plain)
            spans += Span(text.substring(hit.range), hit.kind)
            start = hit.range.last + 1
        }
        if (start < text.length) spans += Span(text.substring(start), plain)
        return spans
    }

    private fun highlights(text: String, from: Int, names: List<Highlight>): List<Highlight> {
        val candidates = names.filter { it.range.first >= from } +
            listOf(command to Kind.COMMAND, action to Kind.ACTION, value to Kind.VALUE).flatMap { (regex, kind) ->
                regex.findAll(text, from).map { Highlight(it.range, kind) }
            }
        val chosen = mutableListOf<Highlight>()
        var end = from
        for (hit in candidates.sortedBy { it.range.first }) {
            if (hit.range.first < end) continue
            chosen += hit
            end = hit.range.last + 1
        }
        return chosen
    }

    private fun namePattern(names: Collection<String>): Regex? {
        val distinct = names.map(String::trim).filter(String::isNotEmpty).distinct().sortedByDescending(String::length)
        if (distinct.isEmpty()) return null
        return Regex(distinct.joinToString("|", """(?<![\w])(?:""", """)(?![\w])""") { Regex.escape(it) })
    }

    fun coords(x: Int, y: Int, z: Int): String = "$x $y $z"
}
