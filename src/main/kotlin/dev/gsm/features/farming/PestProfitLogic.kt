package dev.gsm.features.farming

import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.core.skyblock.SkyBlockRarity
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal object PestProfitLogic {
    sealed interface Event {
        data class KillDrop(val pest: String, val item: String, val amount: Long, val countsKill: Boolean) : Event
        data class RareDrop(val item: String, val amount: Long, val rarity: String? = null) : Event
    }

    data class Line(val item: String, val amount: Long, val value: Double?, val id: String = GardenSuiteLogic.bazaarId(item))

    data class Summary(
        val lines: List<Line>,
        val kills: Long,
        val spraysUsed: Long,
        val sprayCost: Double,
        val dropValue: Double,
        val unpriced: Int,
    ) {
        val profit: Double get() = dropValue - sprayCost
    }

    private val killDrop = Regex("""^You received ([\d,]+)x (.+?) for killing an? (.+?)!$""")
    private val rareDrop = Regex("""^(?:RARE|PET) DROP! (.+?)(?: x([\d,]+))? \((?:\+[\d.,]+[^%()]*|Cocoaleech)\)$""")
    private val petName = Regex("""(${SkyBlockRarity.LABEL_PATTERN}) (.+)""")
    private val killItemByPest = mapOf("Field Mouse" to "Dung", "Lunar Moth" to "Enchanted Sunflower")
    private const val OVERCLOCKER = "Overclocker 3000"

    fun parse(raw: String): Event? {
        val text = stripFormatting(raw).trim()
        killDrop.matchEntire(text)?.let { match ->
            val (amountText, item, pest) = match.destructured
            val amount = SkyBlockNumbers.parseGroupedLong(amountText)?.takeIf { it > 0 } ?: return null
            val killItem = killItemByPest[pest]
            val countsKill = if (killItem != null) item == killItem else item != OVERCLOCKER
            return Event.KillDrop(pest, item, amount, countsKill)
        }
        val match = rareDrop.matchEntire(text)
        if (match == null) {
            if (!text.startsWith("PET DROP! ")) return null
            return petDrop(text.removePrefix("PET DROP! "), 1).takeIf { it.item == "Rat" || it.item == "Slug" }
        }
        val amount = match.groupValues[2].takeIf(String::isNotEmpty)?.let(SkyBlockNumbers::parseGroupedLong) ?: 1L
        if (amount <= 0) return null
        val name = match.groupValues[1]
        return if (text.startsWith("PET DROP! ")) petDrop(name, amount) else Event.RareDrop(name, amount)
    }

    private fun petDrop(name: String, amount: Long): Event.RareDrop {
        val (rarity, item) = petName.matchEntire(name)?.destructured ?: return Event.RareDrop(name, amount)
        return Event.RareDrop(item, amount, rarity)
    }

    fun record(stats: PestProfitStats, event: Event): PestProfitStats = when (event) {
        is Event.KillDrop -> stats.copy(
            drops = stats.drops.plusCount(event.item, event.amount),
            kills = if (event.countsKill) stats.kills.plusCount(event.pest, 1) else stats.kills,
        )
        is Event.RareDrop -> {
            val key = event.rarity?.let { "$it ${event.item}" } ?: event.item
            stats.copy(drops = stats.drops.plusCount(key, event.amount))
        }
    }

    fun recordSpray(stats: PestProfitStats, material: String, amount: Int): PestProfitStats =
        stats.copy(sprays = stats.sprays.plusCount(material, amount.toLong()))

    fun summarize(stats: PestProfitStats, price: (String) -> Double?): Summary = summarize(stats, price, price)

    fun summarize(stats: PestProfitStats, salePrice: (String) -> Double?, purchasePrice: (String) -> Double?): Summary {
        val lines = stats.drops.map { (item, amount) ->
            val pet = petName.matchEntire(item)
            val name = pet?.groupValues?.get(2) ?: item
            val id = pet?.let { SkyBlockItemUtil.petMarketId(SkyBlockNumbers.normalizeItemId(name), it.groupValues[1]) }
                ?: GardenSuiteLogic.bazaarId(item)
            Line(name, amount, quote(id, amount, salePrice), id)
        }.sortedWith(compareByDescending<Line> { it.value ?: -1.0 }.thenByDescending { it.amount })
        val sprayCosts = stats.sprays.map { (material, amount) -> quote(GardenSuiteLogic.bazaarId(material), amount, purchasePrice) }
        return Summary(
            lines = lines,
            kills = stats.kills.values.sum(),
            spraysUsed = stats.sprays.values.sum(),
            sprayCost = sprayCosts.sumOf { it ?: 0.0 },
            dropValue = lines.sumOf { it.value ?: 0.0 },
            unpriced = lines.count { it.value == null } + sprayCosts.count { it == null },
        )
    }

    private fun quote(id: String, amount: Long, price: (String) -> Double?): Double? =
        price(id)?.takeIf { it.isFinite() && it > 0 }
            ?.times(amount)?.takeIf(Double::isFinite)

    private fun Map<String, Long>.plusCount(key: String, amount: Long): Map<String, Long> =
        this + (key to (this[key] ?: 0L) + amount)
}
