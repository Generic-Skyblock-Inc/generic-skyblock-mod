package dev.gsm.features.overlay.scoreboard

import dev.gsm.util.JsonFiles
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import java.nio.file.Path

@Serializable
internal data class MaxwellData(
    val power: String? = null,
    val magicalPower: Int? = null,
    val tunings: List<Tuning>? = null,
) {
    @Serializable
    data class Tuning(val icon: String, val amount: String, val stat: String)
}

internal object MaxwellParser {
    data class Item(val name: String, val lore: List<String>)

    private val selectedChat = Regex("""You selected the (.+?) (?:power )?for your Accessory Bag!""")
    private val unlockedChat = Regex("""Your selected power was set to (.+?)!""")
    private val bagsTitle = Regex("""Your Bags""")
    private val thaumaturgyTitle = Regex("""(?:\(\d+/\d+\) )?Accessory Bag Thaumaturgy""")
    private val selectedLore = Regex("""Selected Power: (.+)""")
    private val bagPowerLore = Regex("""Accessory Power: ([\d,]+)""")
    private val totalPowerLore = Regex("""Total: ([\d,]+) Accessory Power""")
    private val tuningLine = Regex("""\+([\d.,]+)(\S) (.+)""")
    private const val SELECTED_MARKER = "Power is selected!"
    private const val TUNING_HEADING = "Your tuning:"

    fun chatPower(raw: String): String? {
        val line = stripFormatting(raw).trim()
        return (selectedChat.matchEntire(line) ?: unlockedChat.matchEntire(line))?.groupValues?.get(1)
    }

    fun readsScreen(title: String): Boolean {
        val cleanTitle = stripFormatting(title).trim()
        return bagsTitle.matches(cleanTitle) || thaumaturgyTitle.matches(cleanTitle)
    }

    fun container(title: String, items: List<Item>, current: MaxwellData): MaxwellData? {
        if (!readsScreen(title)) return null
        val thaumaturgy = thaumaturgyTitle.matches(stripFormatting(title).trim())
        var next = current
        for (item in items) {
            val lore = item.lore.map { stripFormatting(it).trim() }
            lore.firstNotNullOfOrNull(selectedLore::matchEntire)?.let { next = next.copy(power = it.groupValues[1]) }
            if (thaumaturgy && SELECTED_MARKER in lore) next = next.copy(power = stripFormatting(item.name).trim())
            (lore.firstNotNullOfOrNull(bagPowerLore::matchEntire) ?: lore.firstNotNullOfOrNull(totalPowerLore::matchEntire))
                ?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()?.let { next = next.copy(magicalPower = it) }
            val heading = lore.indexOf(TUNING_HEADING)
            if (thaumaturgy && heading >= 0) {
                next = next.copy(tunings = lore.drop(heading + 1).asSequence()
                    .map(tuningLine::matchEntire).takeWhile { it != null }.filterNotNull()
                    .map { MaxwellData.Tuning(it.groupValues[2], it.groupValues[1], it.groupValues[3]) }
                    .toList())
            }
        }
        return next.takeIf { it != current }
    }
}

internal class MaxwellFile(private val path: Path) {
    fun load(): Map<String, MaxwellData> = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<Map<String, MaxwellData>>(content)
    }.orEmpty()

    fun save(profiles: Map<String, MaxwellData>) {
        JsonFiles.writeAtomic(path, "gsm-scoreboard-maxwell-", JsonFiles.prettyJson.encodeToString<Map<String, MaxwellData>>(profiles.toSortedMap()))
    }
}
