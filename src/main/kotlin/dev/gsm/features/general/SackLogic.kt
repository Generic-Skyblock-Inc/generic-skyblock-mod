package dev.gsm.features.general

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal object SackParser {
    data class Change(val name: String, val delta: Long)

    data class Stored(val name: String, val amount: Long)

    private val changeLine = Regex("""^([+-][\d,]+) (.+) \((.+)\)$""")
    private val sackTitle = Regex("""^.+ Sack$""")
    private val storedLine = Regex("""^Stored: ([\d,.]+[kKmMbB]?)/\S+$""")
    private val gemstoneItem = Regex("""^(?:(?:Rough|Flawed|Fine) )?(.+) Gemstones?$""")
    private val gemstoneLine = Regex("""^(Rough|Flawed|Fine): ([\d,]+)(?: \(.*\))?$""")
    private val gemstoneName = Regex("""^(Rough|Flawed|Fine|Flawless|Perfect) (\w+) Gemstone$""")

    fun isSackMessage(plain: String): Boolean = stripFormatting(plain).trim().startsWith("[Sacks]")

    fun changes(hoverText: String): List<Change> = hoverText.lineSequence().mapNotNull { raw ->
        val match = changeLine.matchEntire(stripFormatting(raw).trim()) ?: return@mapNotNull null
        val delta = SkyBlockNumbers.parseGroupedLong(match.groupValues[1].removePrefix("+")) ?: return@mapNotNull null
        if (delta == 0L) null else Change(match.groupValues[2].trim(), delta)
    }.toList()

    fun isSackMenu(title: String): Boolean = sackTitle.matches(stripFormatting(title).trim())

    fun storedAmount(lore: List<String>): Long? = lore.firstNotNullOfOrNull { line ->
        storedLine.matchEntire(stripFormatting(line).trim())?.groupValues?.get(1)
    }?.let(SkyBlockNumbers::parseCompactNumber)?.toLong()?.takeIf { it >= 0 }

    fun menuContents(itemName: String, lore: List<String>): List<Stored> {
        val name = stripFormatting(itemName).trim()
        if (name.isEmpty()) return emptyList()
        storedAmount(lore)?.let { return listOf(Stored(name, it)) }
        val gem = gemstoneItem.matchEntire(name)?.groupValues?.get(1) ?: return emptyList()
        return lore.mapNotNull { line ->
            val match = gemstoneLine.matchEntire(stripFormatting(line).trim()) ?: return@mapNotNull null
            val amount = SkyBlockNumbers.parseGroupedLong(match.groupValues[2]) ?: return@mapNotNull null
            Stored("${match.groupValues[1]} $gem Gemstone", amount)
        }
    }

    fun marketIds(name: String): List<String> {
        gemstoneName.matchEntire(name)?.let { match ->
            return listOf("${match.groupValues[1].uppercase()}_${match.groupValues[2].uppercase()}_GEM")
        }
        return SkyBlockNumbers.candidateMarketIds(name)
    }
}

internal class SackContents(initial: Map<String, SackItem> = emptyMap()) {
    private val entries = LinkedHashMap(initial)
    val items: Map<String, SackItem> get() = entries

    fun apply(change: SackParser.Change): Boolean {
        val previous = entries[change.name]
        val amount = ((previous?.amount ?: 0L) + change.delta).coerceAtLeast(0L)
        if (previous != null && previous.amount == amount) return false
        entries[change.name] = SackItem(amount, previous?.id)
        return true
    }

    fun store(stored: SackParser.Stored, id: String?): Boolean {
        val previous = entries[stored.name]
        val next = SackItem(stored.amount, id ?: previous?.id)
        if (previous == next) return false
        entries[stored.name] = next
        return true
    }
}

internal object SackValues {
    data class Row(val name: String, val amount: Long, val value: Double?)

    fun rows(
        items: Map<String, SackItem>, chosen: List<String>, limit: Int, price: (String) -> Double?,
    ): List<Row> {
        val all = items.map { (name, item) ->
            val unit = item.id?.let(price) ?: SackParser.marketIds(name).firstNotNullOfOrNull(price)
            Row(name, item.amount, unit?.times(item.amount))
        }
        if (chosen.isEmpty()) {
            return all.filter { it.amount > 0 }
                .sortedWith(compareByDescending<Row> { it.value ?: 0.0 }.thenByDescending { it.amount })
                .take(limit.coerceAtLeast(0))
        }
        val byName = all.associateBy { it.name.lowercase() }
        return chosen.map { wanted -> byName[wanted.lowercase()] ?: Row(wanted, 0, null) }
    }

    fun chosenNames(setting: String): List<String> =
        setting.split(',').map(String::trim).filter(String::isNotEmpty).distinctBy(String::lowercase)
}
