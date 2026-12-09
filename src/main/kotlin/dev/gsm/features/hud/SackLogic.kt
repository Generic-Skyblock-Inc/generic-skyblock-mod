package dev.gsm.features.hud

import dev.gsm.features.economy.EconomyPrices
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import kotlin.math.abs

@Serializable
internal data class SackItem(val amount: Long, val id: String? = null) {
    init {
        require(amount >= 0) { "Negative sack amount" }
        require(id == null || id.isNotBlank()) { "Blank sack item id" }
    }
}

internal object SackParser {
    data class Change(val name: String, val delta: Long)

    data class Stored(val name: String, val amount: Long)

    private val changeLine = Regex("""^([+-][\d,]+) (.+) \((.+)\)$""")
    private val sackWithdraw = Regex("""Moved [\d,]+ .+ from your Sacks to your inventory\.?""")
    private val stashPickup = Regex("""You picked up .+ from your (?:item|material) stash!?""")
    private val sackTitle = Regex("""^.+ Sack$""")
    private val storedLine = Regex("""^Stored: ([\d,.]+[kKmMbB]?)/\S+$""")
    private val gemstoneItem = Regex("""^(?:. )?(?:(?:Rough|Flawed|Fine) )?([^ ]+) Gemstones?$""")
    private val gemstoneLine = Regex("""^(Rough|Flawed|Fine): (\d+(?:\.\d+)?(?:,\d+)*[kKmM]?)(?: \(\d+(?:\.\d+)?(?:,\d+)*[kKmM]?\))?$""")
    private val gemstoneName = Regex("""^(Rough|Flawed|Fine|Flawless|Perfect) (\w+) Gemstone$""")

    fun isSackMessage(plain: String): Boolean = stripFormatting(plain).trim().startsWith("[Sacks]")

    fun isInventoryTransfer(plain: String): Boolean {
        val line = stripFormatting(plain).trim()
        return sackWithdraw.matches(line) || stashPickup.matches(line)
    }

    fun chatChanges(formatted: Component): List<Change> = formatted.toFlatList().asSequence()
        .mapNotNull { (it.style.hoverEvent as? HoverEvent.ShowText)?.value()?.string }
        .distinct()
        .flatMap(::changes)
        .toList()

    fun changes(hoverText: String): List<Change> = hoverText.lineSequence().mapNotNull { raw ->
        val match = changeLine.matchEntire(stripFormatting(raw).trim()) ?: return@mapNotNull null
        val delta = SkyBlockNumbers.parseGroupedLong(match.groupValues[1].removePrefix("+")) ?: return@mapNotNull null
        val name = match.groupValues[2].trim()
        if (delta == 0L || name.isEmpty()) null else Change(name, delta)
    }.toList()

    fun isSackMenu(title: String): Boolean = sackTitle.matches(stripFormatting(title).trim())

    fun storedAmount(lore: List<String>): Long? = lore.firstNotNullOfOrNull { line ->
        storedLine.matchEntire(stripFormatting(line).trim())?.groupValues?.get(1)
    }?.let(SkyBlockNumbers::parseCompactNumber)?.takeIf { it >= 0 && it < Long.MAX_VALUE.toDouble() }?.toLong()

    fun menuContents(itemName: String, lore: List<String>): List<Stored> {
        val name = stripFormatting(itemName).trim()
        if (name.isEmpty()) return emptyList()
        storedAmount(lore)?.let { return listOf(Stored(name, it)) }
        val gem = gemstoneItem.matchEntire(name)?.groupValues?.get(1) ?: return emptyList()
        return lore.mapNotNull { line ->
            val match = gemstoneLine.matchEntire(stripFormatting(line).trim()) ?: return@mapNotNull null
            val amount = SkyBlockNumbers.parseCompactNumber(match.groupValues[2])?.toLong() ?: return@mapNotNull null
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
        val held = previous?.amount ?: 0L
        if (change.delta > Long.MAX_VALUE - held) return false
        val amount = (held + change.delta).coerceAtLeast(0L)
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
            Row(name, item.amount, unit?.takeIf { it > 0.0 }?.times(item.amount)?.takeIf(Double::isFinite))
        }
        if (chosen.isEmpty()) {
            return all.filter { it.amount > 0 }
                .sortedWith(compareByDescending<Row> { it.value ?: 0.0 }.thenByDescending { it.amount })
                .take(limit.coerceAtLeast(0))
        }
        val byName = all.associateBy { it.name.lowercase() }
        return chosen.take(limit.coerceAtLeast(0)).map { wanted -> byName[wanted.lowercase()] ?: Row(wanted, 0, null) }
    }

    fun chosenNames(setting: String): List<String> =
        setting.split(',').map(String::trim).filter(String::isNotEmpty).distinctBy(String::lowercase)
}

internal object SackChatLine {
    data class Value(val added: Double, val removed: Double, val unpriced: Int)

    fun marketIds(name: String, repoIds: List<String>): List<String> = (repoIds + SackParser.marketIds(name)).distinct()

    fun value(changes: List<SackParser.Change>, unitPrice: (String) -> Double?): Value {
        var added = 0.0
        var removed = 0.0
        var unpriced = 0
        for (change in changes) {
            if (change.delta == 0L) continue
            val price = unitPrice(change.name)?.let(EconomyPrices::positivePrice)
            val amount = abs(change.delta.toDouble())
            val current = if (change.delta > 0) added else removed
            val next = price?.let { current + it * amount }?.takeIf(Double::isFinite)
            if (next == null) {
                unpriced++
                continue
            }
            if (change.delta > 0) added = next else removed = next
        }
        return Value(added, removed, unpriced)
    }

    fun gainedItems(changes: List<SackParser.Change>, chosen: List<String>): String? {
        val names = chosen.mapTo(HashSet(), String::lowercase)
        val gained = LinkedHashMap<String, Long>()
        for (change in changes) {
            if (change.delta <= 0 || change.name.lowercase() !in names) continue
            gained.merge(change.name, change.delta, Long::plus)
        }
        if (gained.isEmpty()) return null
        return gained.entries.joinToString(", ") { (name, amount) -> "$name x${formatInteger(amount)}" }
    }

    fun coins(value: Value, minimum: Double): String? {
        val greatest = maxOf(value.added, value.removed)
        if (greatest <= 0.0 || greatest < minimum) return null
        val totals = buildList {
            if (value.added > 0.0) add("+${formatCoins(value.added)}")
            if (value.removed > 0.0) add("-${formatCoins(value.removed)}")
        }
        val unpriced = if (value.unpriced > 0) " (${value.unpriced} unpriced)" else ""
        return "${totals.joinToString(", ")} coins$unpriced"
    }

    fun text(gainedItems: String?, coins: String?): String? {
        if (gainedItems == null && coins == null) return null
        return "sacks" + coins?.let { " $it" }.orEmpty() + gainedItems?.let { ": $it" }.orEmpty()
    }
}
