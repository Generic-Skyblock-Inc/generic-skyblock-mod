package dev.gsm.core.skyblock

import dev.gsm.util.SkyBlockNumbers

object ActionbarParser {
    data class Stats(
        val health: Int? = null,
        val maxHealth: Int? = null,
        val defense: Int? = null,
        val mana: Int? = null,
        val maxMana: Int? = null,
        val overflowMana: Int? = null,
        val secrets: Secrets? = null,
        val vitality: Int? = null,
        val maxVitality: Int? = null,
    )

    data class Secrets(val found: Int, val total: Int)

    private const val NUMBER = """(\d+(?:,\d{3})*)"""
    private const val START = """(?<![-\d,.])"""
    private const val RATIO = """$START$NUMBER\s*/\s*$NUMBER"""
    private val formatting = Regex("""§[0-9a-z]""", RegexOption.IGNORE_CASE)
    private val health = Regex("""$RATIO\s*[❤♥\uE010]""")
    private val defense = Regex("""$START$NUMBER\s*[❈\uE008]""")
    private val mana = Regex("""$RATIO\s*[✎\uE003]""")
    private val overflow = Regex("""$START$NUMBER\s*[ʬ\uE017]""")
    private val vitality = Regex("""$RATIO\s*[♨\uE028]""")
    private val secrets = Regex("""$RATIO\s+Secrets\b""", RegexOption.IGNORE_CASE)
    private val segmentGap = Regex(""" {3,}""")
    const val SEGMENT_SEPARATOR = "     "

    fun parse(text: String): Stats {
        val plain = if ('§' in text) formatting.replace(text, "") else text
        val hp = health.find(plain)
        val mp = mana.find(plain)
        val vp = vitality.find(plain)
        val secretMatch = secrets.find(plain)
        val found = secretMatch.number()
        val total = secretMatch.number(2)
        return Stats(
            health = hp.number(),
            maxHealth = hp.number(2),
            defense = defense.find(plain).number(),
            mana = mp.number(),
            maxMana = mp.number(2),
            overflowMana = overflow.find(plain).number(),
            secrets = if (found != null && total != null && found <= total) Secrets(found, total) else null,
            vitality = vp.number(),
            maxVitality = vp.number(2),
        )
    }

    fun keptSegments(text: String, drops: (String) -> Boolean): List<IntRange>? {
        val gaps = segmentGap.findAll(text).map(MatchResult::range).toList()
        val segments = (listOf(-1) + gaps.map { it.last }).zip(gaps.map { it.first } + text.length) { before, after -> before + 1 until after }
        return segments.filterNot { drops(text.substring(it)) }.takeIf { it.size < segments.size }
    }

    fun isStatSegment(segment: String): Boolean {
        val plain = formatting.replace(segment, "")
        return health.containsMatchIn(plain) || defense.containsMatchIn(plain) || mana.containsMatchIn(plain) ||
            vitality.containsMatchIn(plain)
    }

    private fun MatchResult?.number(group: Int = 1): Int? =
        this?.groupValues?.get(group)?.let(SkyBlockNumbers::parseGroupedInt)
}
