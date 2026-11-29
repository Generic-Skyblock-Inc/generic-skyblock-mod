package dev.gsm.features.overlay

import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting

internal enum class ScoreboardEntry(val label: String) {
    TITLE("Title"),
    LOBBY("Lobby"),
    DATE("Date"),
    TIME("Time"),
    LOCATION("Location"),
    PURSE("Purse"),
    BITS("Bits"),
    CURRENCIES("Currencies"),
    OBJECTIVE("Objective"),
    SLAYER("Slayer quest"),
    EVENTS("Events"),
    FOOTER("Footer"),
}

internal object ScoreboardParser {
    data class Board(val entries: Map<ScoreboardEntry, List<String>>) {
        operator fun get(entry: ScoreboardEntry): List<String> = entries[entry].orEmpty()
    }

    private const val GOLD = 0xFFFFAA00.toInt()
    private val splitIcons = setOf('⚽'.code)
    private val groups = listOf(
        listOf(ScoreboardEntry.TITLE),
        listOf(ScoreboardEntry.LOBBY, ScoreboardEntry.DATE, ScoreboardEntry.TIME, ScoreboardEntry.LOCATION),
        listOf(ScoreboardEntry.PURSE, ScoreboardEntry.BITS, ScoreboardEntry.CURRENCIES),
        listOf(ScoreboardEntry.OBJECTIVE),
        listOf(ScoreboardEntry.SLAYER),
        listOf(ScoreboardEntry.EVENTS),
        listOf(ScoreboardEntry.FOOTER),
    )
    private val lobby = Regex("""^\d{2}/\d{2}/\d{2}\s+\S+.*""")
    private val season = Regex("""^(?:Early |Late )?(?:Spring|Summer|Autumn|Winter) \d{1,2}(?:st|nd|rd|th)$""")
    private val time = Regex("""^\d{1,2}:\d{2}\s*(?:am|pm)\b.*""", RegexOption.IGNORE_CASE)
    private val location = Regex("""^[⏣ф]\s*.+""")
    private val purse = Regex("""^(?:Purse|Piggy):\s*[\d,.]+.*""")
    private val bits = Regex("""^Bits:\s*[\d,.]+.*""")
    private val footer = Regex("""^(?:www|alpha)\.hypixel\.net$""", RegexOption.IGNORE_CASE)
    private val currency = Regex(
        """^(?:Copper|Gems|Motes|North Stars|Heat|Cold|Sowdust|Pelts|Soulflow|Bank|Mithril|Gemstone|Glacite|Fossil Dust):\s*.+""",
    )
    private val objectiveHeader = Regex("""^Objectives?:?$""")
    private val slayerHeader = Regex("""^Slayer Quest:?$""")

    fun parse(title: String, rawLines: List<String>): Board {
        val entries = linkedMapOf<ScoreboardEntry, MutableList<String>>()
        fun add(entry: ScoreboardEntry, line: String) = entries.getOrPut(entry, ::mutableListOf).add(line)
        val cleanTitle = clean(title)
        if (cleanTitle.isNotEmpty()) add(ScoreboardEntry.TITLE, cleanTitle)
        var block: ScoreboardEntry? = null
        for (raw in rawLines) {
            val line = clean(raw)
            if (line.isEmpty()) {
                block = null
                continue
            }
            val single = when {
                objectiveHeader.matches(line) -> {
                    block = ScoreboardEntry.OBJECTIVE
                    continue
                }
                slayerHeader.matches(line) -> {
                    block = ScoreboardEntry.SLAYER
                    continue
                }
                footer.matches(line) -> ScoreboardEntry.FOOTER
                block != null -> block
                lobby.matches(line) -> ScoreboardEntry.LOBBY
                season.matches(line) -> ScoreboardEntry.DATE
                time.matches(line) -> ScoreboardEntry.TIME
                location.matches(line) -> ScoreboardEntry.LOCATION
                purse.matches(line) -> ScoreboardEntry.PURSE
                bits.matches(line) -> ScoreboardEntry.BITS
                currency.matches(line) -> ScoreboardEntry.CURRENCIES
                else -> ScoreboardEntry.EVENTS
            }
            add(single, line)
        }
        return Board(entries)
    }

    data class Options(val shown: Set<ScoreboardEntry>, val compactPurse: Boolean, val gaps: Boolean)

    fun content(board: Board, options: Options): HudContent? {
        val lines = mutableListOf<HudLine>()
        for (group in groups) {
            val groupLines = group.filter { it in options.shown }.flatMap { entryLines(it, board[it], options) }
            if (groupLines.isEmpty()) continue
            if (options.gaps && lines.isNotEmpty()) lines.add(HudLine(emptyList()))
            lines.addAll(groupLines)
        }
        return lines.takeIf { it.isNotEmpty() }?.let(::HudContent)
    }

    private fun entryLines(entry: ScoreboardEntry, values: List<String>, options: Options): List<HudLine> {
        if (values.isEmpty()) return emptyList()
        return when (entry) {
            ScoreboardEntry.TITLE -> values.map { single("§l$it", HudText.YELLOW) }
            ScoreboardEntry.LOBBY -> values.map { single(it, HudText.GRAY) }
            ScoreboardEntry.PURSE -> values.map { labelled(if (options.compactPurse) compactPurse(it) else it, GOLD) }
            ScoreboardEntry.BITS -> values.map { labelled(it, HudText.AQUA) }
            ScoreboardEntry.CURRENCIES -> values.map { labelled(it, HudText.YELLOW) }
            ScoreboardEntry.OBJECTIVE -> listOf(single("Objective", HudText.YELLOW)) + values.map { single(it, HudText.WHITE) }
            ScoreboardEntry.SLAYER -> listOf(single("Slayer Quest", HudText.RED)) + values.map { single(it, HudText.WHITE) }
            ScoreboardEntry.FOOTER -> values.map { single(it, HudText.YELLOW) }
            ScoreboardEntry.DATE, ScoreboardEntry.TIME, ScoreboardEntry.LOCATION, ScoreboardEntry.EVENTS ->
                values.map { single(it, HudText.WHITE) }
        }
    }

    private fun compactPurse(line: String): String {
        val (label, value) = splitLabel(line) ?: return line
        val number = value.substringBefore(' ')
        val amount = number.replace(",", "").toDoubleOrNull()?.takeIf(Double::isFinite) ?: return line
        return label + formatCoins(amount) + value.substring(number.length)
    }

    private fun single(text: String, color: Int) = HudLine(listOf(HudSpan(text, color)))

    private fun labelled(line: String, valueColor: Int): HudLine {
        val (label, value) = splitLabel(line) ?: return single(line, valueColor)
        return HudLine(listOf(HudSpan(label, HudText.GRAY), HudSpan(value, valueColor)))
    }

    fun clean(raw: String): String {
        val stripped = stripFormatting(raw)
        val out = StringBuilder(stripped.length)
        var index = 0
        while (index < stripped.length) {
            val codePoint = stripped.codePointAt(index)
            if (Character.charCount(codePoint) == 1 && codePoint !in splitIcons) out.appendCodePoint(codePoint)
            index += Character.charCount(codePoint)
        }
        return out.toString().trim()
    }

    private fun splitLabel(line: String): Pair<String, String>? {
        val split = line.indexOf(": ")
        if (split <= 0) return null
        return line.substring(0, split + 2) to line.substring(split + 2)
    }
}
