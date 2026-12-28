package dev.gsm.features.hud.scoreboard

import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.hud.ScoreboardEntry
import dev.gsm.features.hud.ScoreboardGroup
import dev.gsm.features.hud.ScoreboardParser
import dev.gsm.ui.hud.HudSpan
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import dev.gsm.util.formatRemaining
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class NumberFormatStyle(val label: String) { LONG("long"), SHORT("short") }

internal enum class NumberDisplay(val label: String) {
    LABEL_FIRST("label first"),
    COLORED_LABEL("colored label"),
    NUMBER_FIRST("number first"),
    NUMBER_FIRST_WHITE_LABEL("number first, white label"),
}

internal enum class ScoreboardPrefix(val id: String, val default: String, val entry: ScoreboardEntry) {
    PURSE("purse", "Purse", ScoreboardEntry.PURSE),
    PIGGY("piggy", "Piggy", ScoreboardEntry.PURSE),
    BANK("bank", "Bank", ScoreboardEntry.BANK),
    BITS("bits", "Bits", ScoreboardEntry.BITS),
    GEMS("gems", "Gems", ScoreboardEntry.GEMS),
    COPPER("copper", "Copper", ScoreboardEntry.COPPER),
    MOTES("motes", "Motes", ScoreboardEntry.MOTES),
    NORTH_STARS("north_stars", "North Stars", ScoreboardEntry.NORTH_STARS),
    SOWDUST("sowdust", "Sowdust", ScoreboardEntry.SOWDUST),
    SOULFLOW("soulflow", "Soulflow", ScoreboardEntry.SOULFLOW),
    HEAT("heat", "Heat", ScoreboardEntry.HEAT),
    COLD("cold", "Cold", ScoreboardEntry.COLD),
    ISLAND("island", "Island", ScoreboardEntry.ISLAND),
    LEVEL("level", "SB Level", ScoreboardEntry.SKYBLOCK_LEVEL),
    PET("pet", "Pet", ScoreboardEntry.PET),
    POWER("power", "Power", ScoreboardEntry.MAXWELL_POWER),
    TUNINGS("tunings", "Tunings", ScoreboardEntry.MAXWELL_TUNINGS),
}

internal data class MayorInfo(
    val mayor: String,
    val perks: List<String>,
    val minister: String?,
    val ministerPerks: List<String>,
    val nextMayorInMs: Long?,
)

internal data class ScoreboardData(
    val board: ScoreboardParser.Board,
    val tab: ScoreboardTabData = ScoreboardTabData(),
    val island: SkyBlockIsland? = null,
    val irlTime: LocalTime? = null,
    val mayor: MayorInfo? = null,
    val party: PartyTracker.Party? = null,
    val quiver: QuiverStatus? = null,
    val maxwell: MaxwellData? = null,
    val slayerStats: SlayerStats? = null,
)

internal data class ScoreboardOptions(
    val shown: Set<ScoreboardEntry>,
    val compactPurse: Boolean = false,
    val gaps: Boolean = true,
    val customTitle: String = "",
    val order: List<ScoreboardEntry> = ScoreboardEntry.entries,
    val numberFormat: NumberFormatStyle = NumberFormatStyle.LONG,
    val numberDisplay: NumberDisplay = NumberDisplay.LABEL_FIRST,
    val hideZero: Boolean = false,
    val prefixes: Map<ScoreboardPrefix, String> = emptyMap(),
    val time24h: Boolean = false,
    val profileName: Boolean = false,
    val magicalPower: Boolean = true,
    val arrowPercent: Boolean = false,
    val mayorTimer: Boolean = true,
    val mayorPerks: Boolean = true,
    val minister: Boolean = true,
    val partyEverywhere: Boolean = true,
    val partyLimit: Int = 5,
)

internal data class ScoreboardRow(val spans: List<HudSpan>, val title: Boolean = false) {
    val text: String get() = spans.joinToString("") { it.text }

    companion object {
        val GAP = ScoreboardRow(emptyList())
    }
}

internal object ScoreboardOrder {
    fun parse(text: String): List<ScoreboardEntry> {
        val wanted = text.split(',').mapNotNull { token ->
            val key = key(token)
            if (key.isEmpty()) null else ScoreboardEntry.entries.firstOrNull { key(it.label) == key || key(it.name) == key }
        }.distinct()
        return wanted + ScoreboardEntry.entries.filter { it !in wanted }
    }

    private fun key(text: String) = text.lowercase().filter(Char::isLetterOrDigit)
}

internal object ScoreboardLines {
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val GRAY = 0xFFAAAAAA.toInt()
    private const val DARK_GRAY = 0xFF555555.toInt()
    private const val RED = 0xFFFF5555.toInt()
    private const val GOLD = 0xFFFFAA00.toInt()
    private const val YELLOW = 0xFFFFFF55.toInt()
    private const val GREEN = 0xFF55FF55.toInt()
    private const val DARK_GREEN = 0xFF00AA00.toInt()
    private const val AQUA = 0xFF55FFFF.toInt()
    private const val DARK_AQUA = 0xFF00AAAA.toInt()
    private const val BLUE = 0xFF5555FF.toInt()
    private const val LIGHT_PURPLE = 0xFFFF55FF.toInt()
    private const val MAX_ARROWS = 2880
    private const val TUNINGS_PER_ROW = 3
    private const val BOLD = "§l"

    private val colorCode = Regex("""&([0-9a-fk-or])""", RegexOption.IGNORE_CASE)
    private val plainNumber = Regex("""(?<![\d.,])\d[\d,]*(?:\.\d+)?(?![\d.,]|[kKmMbB%])""")
    private val lowercaseThousands = Regex("""(?<=\d)k""")
    private val anyNumber = Regex("""-?\d[\d,]*(?:\.\d+)?""")
    private val time12h = DateTimeFormatter.ofPattern("h:mma", Locale.US)
    private val time24h = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val partyIslands = setOf(
        SkyBlockIsland.DUNGEON_HUB, SkyBlockIsland.CRIMSON_ISLE, SkyBlockIsland.KUUDRA,
        SkyBlockIsland.DWARVEN_MINES, SkyBlockIsland.GLACITE_TUNNELS, SkyBlockIsland.MINESHAFT,
    )
    private val mayorColors = mapOf(
        "Aatrox" to DARK_AQUA, "Cole" to YELLOW, "Diana" to DARK_GREEN, "Diaz" to GOLD, "Finnegan" to RED,
        "Foxy" to LIGHT_PURPLE, "Marina" to AQUA, "Paul" to RED, "Scorpius" to LIGHT_PURPLE, "Jerry" to LIGHT_PURPLE,
        "Derpy" to LIGHT_PURPLE,
    )
    private val statColors = mapOf(
        '❤' to RED, '❈' to GREEN, '✦' to WHITE, '❁' to RED, '✎' to AQUA, '☠' to BLUE, '☣' to BLUE,
        '⚔' to YELLOW, '⫽' to RED, '❂' to GOLD, '☯' to AQUA, '♣' to AQUA, '❣' to RED,
        '\uE010' to RED, '\uE008' to GREEN, '\uE022' to WHITE, '\uE00D' to RED, '\uE003' to AQUA, '\uE007' to BLUE,
        '\uE02C' to BLUE, '\uE001' to YELLOW, '\uE00B' to RED, '\uE027' to GOLD, '\uE013' to AQUA, '\uE011' to RED,
    )
    private val powderColors = mapOf(
        ScoreboardTabData.PowderKind.MITHRIL to DARK_GREEN,
        ScoreboardTabData.PowderKind.GEMSTONE to LIGHT_PURPLE,
        ScoreboardTabData.PowderKind.GLACITE to AQUA,
    )
    private val sidebarPowder = Regex("""^(?:᠅\s*)?(Mithril|Gemstone|Glacite)(?: Powder)?:\s*(.+)$""")

    fun rows(data: ScoreboardData, options: ScoreboardOptions): List<ScoreboardRow> {
        val rows = mutableListOf<ScoreboardRow>()
        var lastGroup: ScoreboardGroup? = null
        for (entry in options.order) {
            if (entry !in options.shown) continue
            val entryRows = entryRows(entry, data, options)
            if (entryRows.isEmpty()) continue
            if (options.gaps && lastGroup != null && lastGroup != entry.group) rows += ScoreboardRow.GAP
            rows += entryRows
            lastGroup = entry.group
        }
        return rows
    }

    private fun entryRows(entry: ScoreboardEntry, data: ScoreboardData, options: ScoreboardOptions): List<ScoreboardRow> {
        val board = data.board
        return when (entry) {
            ScoreboardEntry.TITLE -> title(board, options)
            ScoreboardEntry.LOBBY -> board[entry].map { plain(it, GRAY) }
            ScoreboardEntry.DATE, ScoreboardEntry.TIME, ScoreboardEntry.LOCATION, ScoreboardEntry.EVENTS ->
                board.styled(entry).map { plain(it, WHITE) }
            ScoreboardEntry.IRL_TIME -> listOfNotNull(data.irlTime?.let {
                plain((if (options.time24h) time24h else time12h).format(it).lowercase(), GRAY)
            })
            ScoreboardEntry.ISLAND -> listOfNotNull(data.island?.takeIf { it != SkyBlockIsland.UNKNOWN }?.let {
                number(options.prefix(ScoreboardPrefix.ISLAND), it.displayName, GREEN, options)
            })
            ScoreboardEntry.PROFILE -> profile(data, options)
            ScoreboardEntry.PURSE -> board[entry].map { line ->
                val prefix = if (line.startsWith("Piggy")) ScoreboardPrefix.PIGGY else ScoreboardPrefix.PURSE
                val compact = options.compactPurse || options.numberFormat == NumberFormatStyle.SHORT
                currency(prefix, valueOf(line), GOLD, options, compact)
            }.flatten()
            ScoreboardEntry.BANK -> currency(ScoreboardPrefix.BANK, sidebarValue(board, entry) ?: data.tab.bank, GOLD, options)
            ScoreboardEntry.BITS -> board[entry].flatMap { currency(ScoreboardPrefix.BITS, valueOf(it), AQUA, options) }
            ScoreboardEntry.GEMS -> currency(ScoreboardPrefix.GEMS, sidebarValue(board, entry) ?: data.tab.gems, GREEN, options)
            ScoreboardEntry.COPPER -> currency(ScoreboardPrefix.COPPER, sidebarValue(board, entry) ?: data.tab.copper, RED, options)
            ScoreboardEntry.MOTES -> currency(ScoreboardPrefix.MOTES, sidebarValue(board, entry), LIGHT_PURPLE, options)
            ScoreboardEntry.NORTH_STARS ->
                currency(ScoreboardPrefix.NORTH_STARS, sidebarValue(board, entry), LIGHT_PURPLE, options)
            ScoreboardEntry.SOWDUST ->
                currency(ScoreboardPrefix.SOWDUST, sidebarValue(board, entry) ?: data.tab.sowdust, DARK_GREEN, options)
            ScoreboardEntry.SOULFLOW ->
                currency(ScoreboardPrefix.SOULFLOW, sidebarValue(board, entry) ?: data.tab.soulflow, DARK_AQUA, options)
            ScoreboardEntry.CURRENCIES -> board[entry].map { line ->
                val label = line.substringBefore(": ", "")
                if (label.isEmpty()) plain(line, YELLOW) else number(label, valueOf(line), YELLOW, options)
            }
            ScoreboardEntry.SKYBLOCK_LEVEL -> skyblockLevel(data.tab, options)
            ScoreboardEntry.PET -> pet(data.tab, options)
            ScoreboardEntry.MAXWELL_POWER -> maxwellPower(data, options)
            ScoreboardEntry.MAXWELL_TUNINGS -> tunings(data, options)
            ScoreboardEntry.QUIVER -> quiver(data, options)
            ScoreboardEntry.HEAT -> currency(ScoreboardPrefix.HEAT, sidebarValue(board, entry), RED, options, compact = false)
            ScoreboardEntry.COLD -> currency(ScoreboardPrefix.COLD, sidebarValue(board, entry), AQUA, options, compact = false)
            ScoreboardEntry.POWDER -> powder(data, options)
            ScoreboardEntry.OBJECTIVE -> block("Objective", YELLOW, board.styled(entry))
            ScoreboardEntry.SLAYER -> block("Slayer Quest", RED, board.styled(entry))
            ScoreboardEntry.SLAYER_STATS -> slayerStats(data, options)
            ScoreboardEntry.MAYOR -> mayor(data, options)
            ScoreboardEntry.PARTY -> party(data, options)
            ScoreboardEntry.FOOTER -> board[entry].map { plain(it, YELLOW) }
        }
    }

    private fun title(board: ScoreboardParser.Board, options: ScoreboardOptions): List<ScoreboardRow> {
        val custom = options.customTitle.trim()
        if (custom.isNotEmpty()) return listOf(ScoreboardRow(listOf(HudSpan(BOLD + colors(custom), YELLOW)), title = true))
        return board[ScoreboardEntry.TITLE].map { ScoreboardRow(listOf(HudSpan(BOLD + it, YELLOW)), title = true) }
    }

    private fun profile(data: ScoreboardData, options: ScoreboardOptions): List<ScoreboardRow> {
        val sidebarType = data.board[ScoreboardEntry.PROFILE].firstOrNull()
        val name = data.tab.profileName
        if (sidebarType == null && name == null) return emptyList()
        val (kind, color) = when (sidebarType?.firstOrNull() ?: data.tab.profileSymbol) {
            '♲' -> "Ironman" to GRAY
            '☀' -> "Stranded" to GREEN
            'Ⓑ' -> "Bingo" to AQUA
            else -> "Normal" to YELLOW
        }
        val symbol = sidebarType?.firstOrNull() ?: data.tab.profileSymbol
        val label = if (options.profileName && name != null) name else kind
        return listOf(plain(if (symbol != null) "$symbol $label" else label, color))
    }

    private fun skyblockLevel(tab: ScoreboardTabData, options: ScoreboardOptions): List<ScoreboardRow> {
        val level = tab.skyblockLevel ?: return emptyList()
        val row = number(options.prefix(ScoreboardPrefix.LEVEL), "[$level]", AQUA, options)
        val xp = tab.skyblockXp ?: return listOf(row)
        return listOf(row.copy(spans = row.spans + HudSpan(" ($xp/100)", GRAY)))
    }

    private fun pet(tab: ScoreboardTabData, options: ScoreboardOptions): List<ScoreboardRow> {
        val name = tab.pet ?: return emptyList()
        val progress = tab.petProgress
        return buildList {
            add(number(options.prefix(ScoreboardPrefix.PET), name, WHITE, options))
            when {
                progress == null -> Unit
                progress.startsWith("MAX", ignoreCase = true) -> add(plain(" MAX", GREEN))
                else -> add(plain(" ${compactProgress(progress)}", YELLOW))
            }
        }
    }

    private fun compactProgress(progress: String): String =
        formatNumber(progress, NumberFormatStyle.SHORT).replace(lowercaseThousands, "K")

    private fun maxwellPower(data: ScoreboardData, options: ScoreboardOptions): List<ScoreboardRow> {
        if (data.island == SkyBlockIsland.RIFT) return emptyList()
        val prefix = options.prefix(ScoreboardPrefix.POWER)
        val power = data.maxwell?.power ?: return listOf(number(prefix, "open your bags", RED, options))
        val row = number(prefix, power, GREEN, options)
        val magicalPower = data.maxwell.magicalPower?.takeIf { options.magicalPower } ?: return listOf(row)
        return listOf(row.copy(spans = row.spans + listOf(
            HudSpan(" (", GRAY), HudSpan(formatNumber(formatInteger(magicalPower), options.numberFormat), GOLD), HudSpan(")", GRAY),
        )))
    }

    private fun tunings(data: ScoreboardData, options: ScoreboardOptions): List<ScoreboardRow> {
        if (data.island == SkyBlockIsland.RIFT) return emptyList()
        val tunings = data.maxwell?.tunings ?: return emptyList()
        val prefix = options.prefix(ScoreboardPrefix.TUNINGS)
        if (tunings.isEmpty()) return listOf(number(prefix, "none", RED, options))
        return tunings.chunked(TUNINGS_PER_ROW).mapIndexed { index, chunk ->
            val spans = chunk.flatMapIndexed { position, tuning ->
                val color = statColors[tuning.icon.firstOrNull()] ?: WHITE
                listOfNotNull(HudSpan(", ", GRAY).takeIf { position > 0 }, HudSpan(tuning.icon + tuning.amount, color))
            }
            if (index == 0) ScoreboardRow(listOf(HudSpan("$prefix: ", GRAY)) + spans) else ScoreboardRow(listOf(HudSpan(" ", GRAY)) + spans)
        }
    }

    private fun quiver(data: ScoreboardData, options: ScoreboardOptions): List<ScoreboardRow> {
        if (data.island == SkyBlockIsland.RIFT) return emptyList()
        val quiver = data.quiver ?: return emptyList()
        if (options.hideZero && quiver.amount == 0) return emptyList()
        val percent = quiver.amount * 100 / MAX_ARROWS
        val color = when {
            percent <= 10 -> RED
            percent <= 25 -> GOLD
            percent <= 50 -> YELLOW
            percent <= 75 -> DARK_GREEN
            else -> GREEN
        }
        val amount = if (options.arrowPercent) "$percent%" else formatInteger(quiver.amount)
        return listOf(number(quiver.arrow, amount, color, options))
    }

    private fun powder(data: ScoreboardData, options: ScoreboardOptions): List<ScoreboardRow> {
        val powders = data.tab.powders.ifEmpty {
            data.board[ScoreboardEntry.POWDER].mapNotNull { line ->
                val match = sidebarPowder.matchEntire(line) ?: return@mapNotNull null
                val kind = ScoreboardTabData.PowderKind.entries.first { it.label == match.groupValues[1] }
                ScoreboardTabData.Powder(kind, match.groupValues[2].trim())
            }
        }
        val visible = powders.filter { !options.hideZero || !isZero(it.amount) }
        if (visible.isEmpty()) return emptyList()
        return listOf(plain(BOLD + "Powder", BLUE)) + visible.map { powder ->
            val row = number(powder.kind.label, formatNumber(powder.amount, options.numberFormat), powderColors.getValue(powder.kind), options)
            row.copy(spans = listOf(HudSpan(" - ", DARK_GRAY)) + row.spans)
        }
    }

    private fun slayerStats(data: ScoreboardData, options: ScoreboardOptions): List<ScoreboardRow> {
        if (data.board[ScoreboardEntry.SLAYER].isEmpty()) return emptyList()
        val stats = data.slayerStats ?: return emptyList()
        return buildList {
            val header = mutableListOf(HudSpan("Slayer Stats", RED))
            stats.level?.let { header += HudSpan(" (LVL $it)", GRAY) }
            add(ScoreboardRow(header))
            stats.nextLevelXp?.let { add(indented(number("Next LVL", "${formatNumber(it, options.numberFormat)} XP", LIGHT_PURPLE, options))) }
            if (stats.level != null && stats.nextLevelXp == null) add(indented(number("Next LVL", "MAXED", GREEN, options)))
            stats.meterXp?.let { add(indented(number("RNG Meter", "${formatNumber(it, options.numberFormat)} XP", LIGHT_PURPLE, options))) }
        }
    }

    private fun mayor(data: ScoreboardData, options: ScoreboardOptions): List<ScoreboardRow> {
        if (data.island == SkyBlockIsland.RIFT) return emptyList()
        val mayor = data.mayor ?: return emptyList()
        val mayorColor = mayorColor(mayor.mayor)
        return buildList {
            val head = mutableListOf(HudSpan(mayor.mayor, mayorColor))
            if (options.mayorTimer && mayor.nextMayorInMs != null) {
                head += listOf(HudSpan(" (", GRAY), HudSpan(formatRemaining(mayor.nextMayorInMs), YELLOW), HudSpan(")", GRAY))
            }
            add(ScoreboardRow(head))
            if (options.mayorPerks) mayor.perks.forEach { add(perk(it, mayorColor)) }
            val minister = mayor.minister?.takeIf { options.minister } ?: return@buildList
            val ministerColor = mayorColor(minister)
            add(plain(minister, ministerColor))
            if (options.mayorPerks) mayor.ministerPerks.forEach { add(perk(it, ministerColor)) }
        }
    }

    private fun party(data: ScoreboardData, options: ScoreboardOptions): List<ScoreboardRow> {
        val party = data.party ?: return emptyList()
        val island = data.island
        if (island == SkyBlockIsland.CATACOMBS) return emptyList()
        if (!options.partyEverywhere && island !in partyIslands) return emptyList()
        val others = party.members.filter { !it.equals(party.leader, ignoreCase = true) }
        val listed = listOfNotNull(party.leader) + others
        return listOf(plain(BOLD + "Party (${party.members.size})", BLUE)) + listed.take(options.partyLimit).map { name ->
            val spans = mutableListOf(HudSpan(" - ", DARK_GRAY), HudSpan(name, WHITE))
            if (name == party.leader) spans += HudSpan(" ♚", GOLD)
            ScoreboardRow(spans)
        }
    }

    private fun block(header: String, color: Int, lines: List<String>): List<ScoreboardRow> =
        if (lines.isEmpty()) emptyList() else listOf(plain(header, color)) + lines.map { plain(it, WHITE) }

    private fun perk(name: String, color: Int) = ScoreboardRow(listOf(HudSpan(" - ", DARK_GRAY), HudSpan(name, color)))

    private fun mayorColor(name: String): Int = mayorColors.entries.firstOrNull { name.contains(it.key, ignoreCase = true) }?.value ?: YELLOW

    private fun currency(
        prefix: ScoreboardPrefix, value: String?, color: Int, options: ScoreboardOptions,
        compact: Boolean = options.numberFormat == NumberFormatStyle.SHORT,
    ): List<ScoreboardRow> {
        val raw = value?.trim()?.takeIf(String::isNotEmpty) ?: return emptyList()
        if (options.hideZero && isZero(raw)) return emptyList()
        val shown = if (compact) formatNumber(raw, NumberFormatStyle.SHORT) else raw
        return listOf(number(options.prefix(prefix), shown, color, options))
    }

    private fun number(label: String, value: String, color: Int, options: ScoreboardOptions): ScoreboardRow = ScoreboardRow(
        when (options.numberDisplay) {
            NumberDisplay.LABEL_FIRST -> listOf(HudSpan("$label: ", GRAY), HudSpan(value, color))
            NumberDisplay.COLORED_LABEL -> listOf(HudSpan("$label: $value", color))
            NumberDisplay.NUMBER_FIRST -> listOf(HudSpan(value, color), HudSpan(" $label", color))
            NumberDisplay.NUMBER_FIRST_WHITE_LABEL -> listOf(HudSpan(value, color), HudSpan(" $label", WHITE))
        },
    )

    private fun indented(row: ScoreboardRow) = row.copy(spans = listOf(HudSpan(" ", GRAY)) + row.spans)

    private fun plain(text: String, color: Int) = ScoreboardRow(listOf(HudSpan(text, color)))

    private fun sidebarValue(board: ScoreboardParser.Board, entry: ScoreboardEntry): String? =
        board[entry].firstOrNull()?.let(::valueOf)

    private fun valueOf(line: String): String = line.substringAfter(": ", line)

    private fun colors(text: String) = colorCode.replace(text, "§\$1")

    private fun ScoreboardOptions.prefix(prefix: ScoreboardPrefix): String =
        prefixes[prefix]?.trim()?.takeIf(String::isNotEmpty)?.let(::colors) ?: prefix.default

    fun formatNumber(value: String, format: NumberFormatStyle): String {
        if (format == NumberFormatStyle.LONG) return value
        return plainNumber.replace(value) { match ->
            SkyBlockNumbers.parseGroupedDouble(match.value)?.let(::formatCoins) ?: match.value
        }
    }

    private fun isZero(value: String): Boolean =
        anyNumber.find(value)?.value?.let(SkyBlockNumbers::parseGroupedDouble) == 0.0
}
