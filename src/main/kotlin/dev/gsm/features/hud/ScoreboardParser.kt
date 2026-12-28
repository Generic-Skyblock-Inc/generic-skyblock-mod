package dev.gsm.features.hud

import dev.gsm.core.skyblock.CurrencyLines
import dev.gsm.util.stripFormatting

internal enum class ScoreboardGroup { TITLE, INFO, ECONOMY, PLAYER, MINING, OBJECTIVE, SLAYER, MAYOR, PARTY, EVENTS, FOOTER }

internal enum class ScoreboardEntry(val label: String, val group: ScoreboardGroup, val shownByDefault: Boolean = true) {
    TITLE("Title", ScoreboardGroup.TITLE),
    LOBBY("Lobby", ScoreboardGroup.INFO),
    DATE("Date", ScoreboardGroup.INFO),
    TIME("Time", ScoreboardGroup.INFO),
    IRL_TIME("Irl time", ScoreboardGroup.INFO, shownByDefault = false),
    ISLAND("Island", ScoreboardGroup.INFO, shownByDefault = false),
    LOCATION("Location", ScoreboardGroup.INFO),
    PROFILE("Profile", ScoreboardGroup.INFO),
    PURSE("Purse", ScoreboardGroup.ECONOMY),
    BANK("Bank", ScoreboardGroup.ECONOMY),
    BITS("Bits", ScoreboardGroup.ECONOMY),
    GEMS("Gems", ScoreboardGroup.ECONOMY),
    COPPER("Copper", ScoreboardGroup.ECONOMY),
    MOTES("Motes", ScoreboardGroup.ECONOMY),
    NORTH_STARS("North stars", ScoreboardGroup.ECONOMY),
    SOWDUST("Sowdust", ScoreboardGroup.ECONOMY),
    SOULFLOW("Soulflow", ScoreboardGroup.ECONOMY),
    CURRENCIES("Currencies", ScoreboardGroup.ECONOMY),
    SKYBLOCK_LEVEL("Skyblock level", ScoreboardGroup.PLAYER),
    PET("Pet", ScoreboardGroup.PLAYER),
    MAXWELL_POWER("Maxwell power", ScoreboardGroup.PLAYER),
    MAXWELL_TUNINGS("Maxwell tunings", ScoreboardGroup.PLAYER, shownByDefault = false),
    QUIVER("Quiver", ScoreboardGroup.PLAYER),
    HEAT("Heat", ScoreboardGroup.MINING),
    COLD("Cold", ScoreboardGroup.MINING),
    POWDER("Powder", ScoreboardGroup.MINING),
    OBJECTIVE("Objective", ScoreboardGroup.OBJECTIVE),
    SLAYER("Slayer quest", ScoreboardGroup.SLAYER),
    SLAYER_STATS("Slayer stats", ScoreboardGroup.SLAYER),
    MAYOR("Mayor", ScoreboardGroup.MAYOR),
    PARTY("Party", ScoreboardGroup.PARTY),
    EVENTS("Events", ScoreboardGroup.EVENTS),
    FOOTER("Footer", ScoreboardGroup.FOOTER, shownByDefault = false),
}

internal object ScoreboardParser {
    data class Board(val entries: Map<ScoreboardEntry, List<String>>, val styledEntries: Map<ScoreboardEntry, List<String>>) {
        operator fun get(entry: ScoreboardEntry): List<String> = entries[entry].orEmpty()

        fun styled(entry: ScoreboardEntry): List<String> = styledEntries[entry].orEmpty()
    }

    private val splitIcons = setOf('⚽'.code)
    private val lobby = Regex("""^\d{2}/\d{2}/\d{2}\s+\S+.*""")
    private val season = Regex("""^(?:Early |Late )?(?:Spring|Summer|Autumn|Winter) \d{1,2}(?:st|nd|rd|th)$""")
    private val time = Regex("""^\d{1,2}:\d{2}\s*(?:am|pm)\b.*""", RegexOption.IGNORE_CASE)
    private val location = Regex("""^[⏣ф\uE067\uE020]\s*.+""")
    private val profileType = Regex("""^[♲☀Ⓑ]\s*(?:Ironman|Stranded|Bingo)\b.*""")
    private val footer = Regex("""^(?:www|alpha)\.hypixel\.net$""", RegexOption.IGNORE_CASE)
    private val powder = Regex("""^(?:᠅\s*)?(?:Mithril|Gemstone|Glacite)(?: Powder)?:\s*[\d,.]+.*""")
    private val labelled = listOf(
        Regex("""^Bank:\s*.+""") to ScoreboardEntry.BANK,
        Regex("""^Gems:\s*.+""") to ScoreboardEntry.GEMS,
        Regex("""^Copper:\s*.+""") to ScoreboardEntry.COPPER,
        Regex("""^Motes:\s*.+""") to ScoreboardEntry.MOTES,
        Regex("""^North Stars:\s*.+""") to ScoreboardEntry.NORTH_STARS,
        Regex("""^Sowdust:\s*.+""") to ScoreboardEntry.SOWDUST,
        Regex("""^Soulflow:\s*.+""") to ScoreboardEntry.SOULFLOW,
        Regex("""^Heat:\s*.+""") to ScoreboardEntry.HEAT,
        Regex("""^Cold:\s*.+""") to ScoreboardEntry.COLD,
        Regex("""^(?:Pelts|Fossil Dust):\s*.+""") to ScoreboardEntry.CURRENCIES,
    )
    private val objectiveHeader = Regex("""^(?:Objectives?|Quest):?(?:\s+[⬅⬆⬇⬈⬉⬊⬋➡])?$""")
    private val leadingBlank = Regex("""^(?:§.|\s)+""")
    private val trailingBlank = Regex("""(?:§.|\s)+$""")
    private val slayerHeader = Regex("""^Slayer Quest:?$""")

    fun parse(title: String, rawLines: List<String>): Board {
        val entries = linkedMapOf<ScoreboardEntry, MutableList<String>>()
        val styledEntries = linkedMapOf<ScoreboardEntry, MutableList<String>>()
        fun add(entry: ScoreboardEntry, line: String, raw: String) {
            entries.getOrPut(entry, ::mutableListOf).add(line)
            styledEntries.getOrPut(entry, ::mutableListOf).add(styled(raw))
        }
        val cleanTitle = clean(title)
        if (cleanTitle.isNotEmpty()) add(ScoreboardEntry.TITLE, cleanTitle, title)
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
                else -> classify(line)
            }
            add(single, line, raw)
        }
        return Board(entries, styledEntries)
    }

    private fun classify(line: String): ScoreboardEntry = when {
        lobby.matches(line) -> ScoreboardEntry.LOBBY
        season.matches(line) -> ScoreboardEntry.DATE
        time.matches(line) -> ScoreboardEntry.TIME
        location.matches(line) -> ScoreboardEntry.LOCATION
        profileType.matches(line) -> ScoreboardEntry.PROFILE
        CurrencyLines.purseLine.containsMatchIn(line) -> ScoreboardEntry.PURSE
        CurrencyLines.bitsLine.containsMatchIn(line) -> ScoreboardEntry.BITS
        powder.matches(line) -> ScoreboardEntry.POWDER
        else -> labelled.firstOrNull { (pattern, _) -> pattern.matches(line) }?.second ?: ScoreboardEntry.EVENTS
    }

    fun clean(raw: String): String = withoutSplitIcons(stripFormatting(raw)).trim()

    fun styled(raw: String): String = withoutSplitIcons(raw)
        .replace(trailingBlank, "")
        .replace(leadingBlank) { match -> match.value.filterNot { it.isWhitespace() } }

    private fun withoutSplitIcons(text: String): String {
        val out = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            if (Character.charCount(codePoint) == 1 && codePoint !in splitIcons) out.appendCodePoint(codePoint)
            index += Character.charCount(codePoint)
        }
        return out.toString()
    }
}
