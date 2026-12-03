package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature

@GsmFeature
internal object PlayerChatFormat : Feature("player_chat_format", "Player Chat Format", "tidies ranks, levels and channel prefixes", Category.CHAT) {
    private val ranks = dropdown("ranks", "Ranks", PlayerChatFormatLogic.RankStyle.entries.map { it.label }, PlayerChatFormatLogic.RankStyle.SHORT.label)
    private val hideLevel = toggle("hide_level", "Hide SkyBlock Level")
    private val levelColorName = toggle("level_color_name", "Color Names by SkyBlock Level", true)
    private val compactPrefixes = toggle("compact_prefixes", "Short Party and Guild Prefixes", true)

    fun edits(plain: String): List<PlayerChatFormatLogic.Edit> {
        if (!enabled || !GsmMod.skyBlock.onHypixel) return emptyList()
        val rankStyle = PlayerChatFormatLogic.RankStyle.entries.firstOrNull { it.label == ranks.value } ?: PlayerChatFormatLogic.RankStyle.KEEP
        return PlayerChatFormatLogic.edits(
            plain, PlayerChatFormatLogic.Options(rankStyle, hideLevel.value, levelColorName.value, compactPrefixes.value),
        )
    }
}

internal object PlayerChatFormatLogic {
    enum class RankStyle(val label: String) { KEEP("keep"), SHORT("short"), HIDE("hide") }

    data class Options(val ranks: RankStyle, val hideLevel: Boolean, val levelColorName: Boolean, val compactPrefixes: Boolean)

    sealed interface Edit {
        val range: IntRange

        data class Replace(override val range: IntRange, val text: String) : Edit
        data class CopyColor(override val range: IntRange, val from: Int) : Edit
    }

    private val playerLine = Regex(
        """^(?:(?<channel>Party|Guild|Officer|Co-op) > |(?:From|To) )?(?<level>\[(?<levelDigits>\d{1,3})] )?(?:[^\w\s\[]{1,2} )?""" +
            """(?<rank>\[(?<rankWord>VIP|MVP|YOUTUBE|ADMIN|MOD|HELPER|GM|OWNER|STAFF|PIG|INNIT|EVENTS|MOJANG)\+{0,3}] )?""" +
            """(?<name>\w{1,16})(?: [^\s:]{1,16}){0,2}: """,
    )
    private val shortRanks = mapOf("VIP" to "V", "MVP" to "M", "YOUTUBE" to "YT", "ADMIN" to "A")
    private val shortChannels = mapOf("Party" to "P", "Guild" to "G", "Officer" to "O", "Co-op" to "CC")

    data class Sender(val name: String, val decorated: Boolean)

    fun sender(plain: String): Sender? {
        val groups = playerLine.find(plain)?.groups ?: return null
        val name = groups["name"] ?: return null
        val direct = plain.startsWith("From ") || plain.startsWith("To ")
        return Sender(name.value, direct || groups["channel"] != null || groups["level"] != null || groups["rank"] != null)
    }

    fun edits(plain: String, options: Options): List<Edit> {
        val match = playerLine.find(plain) ?: return emptyList()
        val groups = match.groups
        val edits = mutableListOf<Edit>()
        val channel = groups["channel"]
        if (options.compactPrefixes && channel != null) edits += Edit.Replace(channel.range, shortChannels.getValue(channel.value))
        val level = groups["level"]
        val name = groups["name"] ?: return emptyList()
        val levelDigits = groups["levelDigits"]
        if (levelDigits != null && options.levelColorName) edits += Edit.CopyColor(name.range, levelDigits.range.first)
        if (level != null && options.hideLevel) edits += Edit.Replace(level.range, "")
        val rank = groups["rank"]
        val rankWord = groups["rankWord"]
        if (rank != null && rankWord != null) {
            when (options.ranks) {
                RankStyle.KEEP -> Unit
                RankStyle.HIDE -> edits += Edit.Replace(rank.range, "")
                RankStyle.SHORT -> shortRanks[rankWord.value]?.let { edits += Edit.Replace(rankWord.range, it) }
            }
        }
        return edits.sortedByDescending { it.range.first }
    }

    fun apply(line: StyledLine, edits: List<Edit>) {
        for (edit in edits) {
            when (edit) {
                is Edit.Replace -> line.replace(edit.range, edit.text)
                is Edit.CopyColor -> line.styleAt(edit.from).color?.let { color -> line.restyle(edit.range) { it.withColor(color) } }
            }
        }
    }
}
