package dev.gsm.features.overlay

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
    data class Board(val entries: Map<ScoreboardEntry, List<String>>) {
        operator fun get(entry: ScoreboardEntry): List<String> = entries[entry].orEmpty()
    }

    private val splitIcons = setOf('⚽'.code)
    private val lobby = Regex("""^\d{2}/\d{2}/\d{2}\s+\S+.*""")
    private val season = Regex("""^(?:Early |Late )?(?:Spring|Summer|Autumn|Winter) \d{1,2}(?:st|nd|rd|th)$""")
    private val time = Regex("""^\d{1,2}:\d{2}\s*(?:am|pm)\b.*""", RegexOption.IGNORE_CASE)
    private val location = Regex("""^[⏣ф\uE067\uE020]\s*.+""")
    private val profileType = Regex("""^[♲☀Ⓑ]\s*(?:Ironman|Stranded|Bingo)\b.*""")
    private val purse = Regex("""^(?:Purse|Piggy):\s*[\d,.]+.*""")
    private val bits = Regex("""^Bits:\s*[\d,.]+.*""")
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
    private val objectiveHeader = Regex("""^(?:Objectives?|Quest):?$""")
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
                else -> classify(line)
            }
            add(single, line)
        }
        return Board(entries)
    }

    private fun classify(line: String): ScoreboardEntry = when {
        lobby.matches(line) -> ScoreboardEntry.LOBBY
        season.matches(line) -> ScoreboardEntry.DATE
        time.matches(line) -> ScoreboardEntry.TIME
        location.matches(line) -> ScoreboardEntry.LOCATION
        profileType.matches(line) -> ScoreboardEntry.PROFILE
        purse.matches(line) -> ScoreboardEntry.PURSE
        bits.matches(line) -> ScoreboardEntry.BITS
        powder.matches(line) -> ScoreboardEntry.POWDER
        else -> labelled.firstOrNull { (pattern, _) -> pattern.matches(line) }?.second ?: ScoreboardEntry.EVENTS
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
}
