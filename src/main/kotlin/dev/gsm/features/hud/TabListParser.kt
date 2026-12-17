package dev.gsm.features.hud

import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.stripFormatting

internal enum class TabCategory(val label: String) {
    SKILLS("Skills"),
    STATS("Stats"),
    PET("Pet"),
    PROFILE("Profile"),
    COLLECTION("Collection"),
    EVENTS("Events"),
    ISLAND("Island"),
    PLAYERS("Players"),
}

internal object TabListParser {
    data class Section(val name: String, val header: List<HudSpan>, val lines: List<List<HudSpan>>)

    private const val PLAYERS = "Players"
    private const val BOLD = "§l"
    private val playersColumn = Regex("""(?:Players|Coop|Party) \(\d+\)|Island""")
    private val guestsHeader = Regex("""Guests \(\d+\)""")
    private val infoColumn = Regex("""(?:Account )?Info|(?:Player|Dungeon) Stats""")
    private val eventSections = setOf("Event", "Events", "Election", "Fire Sales", "Fire Sale")

    fun parse(entries: List<List<HudSpan>>): List<Section> {
        val sections = linkedMapOf<String, MutableSection>()
        var current: MutableSection? = null
        var readingPlayers = false
        for (entry in entries) {
            val plain = plain(entry)
            val trimmed = plain.trim()
            if (trimmed.isEmpty()) continue
            if (playersColumn.matches(trimmed)) {
                readingPlayers = true
                current = sections.getOrPut(PLAYERS) { MutableSection(PLAYERS, emptyList()) }
                continue
            }
            if (guestsHeader.matches(trimmed)) {
                current = sections.getOrPut(PLAYERS) { MutableSection(PLAYERS, emptyList()) }
                continue
            }
            if (infoColumn.matches(trimmed)) {
                readingPlayers = false
                continue
            }
            if (!readingPlayers && startsSection(plain, current?.name)) {
                val name = plain.substringBefore(':').trim()
                val section = sections.getOrPut(name) { MutableSection(name, trim(entry)) }
                current = section
                continue
            }
            current?.lines?.add(trim(entry))
        }
        return sections.values.map { Section(it.name, it.header, it.lines.toList()) }
    }

    fun category(sectionName: String): TabCategory = when {
        sectionName == PLAYERS -> TabCategory.PLAYERS
        sectionName == "Skills" -> TabCategory.SKILLS
        sectionName == "Stats" -> TabCategory.STATS
        sectionName == "Pet" -> TabCategory.PET
        sectionName == "Profile" -> TabCategory.PROFILE
        sectionName == "Collection" -> TabCategory.COLLECTION
        sectionName in eventSections -> TabCategory.EVENTS
        else -> TabCategory.ISLAND
    }

    fun content(sections: List<Section>, category: TabCategory): HudContent? {
        val lines = buildList {
            for (section in sections) {
                if (category(section.name) != category) continue
                add(HudLine(boldHeader(section)))
                section.lines.forEach { add(HudLine(it)) }
            }
        }
        return lines.takeIf { it.isNotEmpty() }?.let(::HudContent)
    }

    fun plain(spans: List<HudSpan>): String = stripFormatting(spans.joinToString("") { it.text })

    fun trim(spans: List<HudSpan>): List<HudSpan> {
        val first = spans.indexOfFirst { stripFormatting(it.text).isNotBlank() }
        if (first == -1) return emptyList()
        val last = spans.indexOfLast { stripFormatting(it.text).isNotBlank() }
        return spans.subList(first, last + 1).mapIndexed { index, span ->
            var text = span.text
            if (index == 0) text = trimLeadingKeepingCodes(text)
            if (index == last - first) text = text.trimEnd()
            if (text == span.text) span else span.copy(text = text)
        }
    }

    private fun boldHeader(section: Section): List<HudSpan> {
        val header = section.header.ifEmpty { listOf(HudSpan(section.name, HudText.AQUA)) }
        return header.mapIndexed { index, span -> if (index == 0) span.copy(text = BOLD + span.text) else span }
    }

    private fun startsSection(plain: String, currentName: String?): Boolean {
        if (plain.startsWith(" ") || ':' !in plain) return false
        val endsMiningEvent = currentName?.startsWith("Mining Event") == true && plain.lowercase().startsWith("ends in")
        return !endsMiningEvent
    }

    private fun trimLeadingKeepingCodes(text: String): String {
        val codes = StringBuilder()
        var index = 0
        while (index < text.length) {
            val char = text[index]
            when {
                char == '§' && index + 1 < text.length -> {
                    codes.append(text, index, index + 2)
                    index += 2
                }
                char.isWhitespace() -> index++
                else -> break
            }
        }
        return if (index == 0) text else codes.append(text, index, text.length).toString()
    }

    private class MutableSection(val name: String, val header: List<HudSpan>) {
        val lines = mutableListOf<List<HudSpan>>()
    }
}
