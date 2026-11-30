package dev.gsm.features.farming

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal object PestProfitLogic {
    sealed interface Event {
        data class KillDrop(val pest: String, val item: String, val amount: Long, val countsKill: Boolean) : Event
        data class RareDrop(val item: String, val amount: Long) : Event
    }

    data class Line(val item: String, val amount: Long, val value: Double?)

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
        val match = rareDrop.matchEntire(text) ?: return null
        val amount = match.groupValues[2].takeIf(String::isNotEmpty)?.let(SkyBlockNumbers::parseGroupedLong) ?: 1L
        return Event.RareDrop(match.groupValues[1], amount).takeIf { amount > 0 }
    }

    fun record(stats: PestProfitStats, event: Event): PestProfitStats = when (event) {
        is Event.KillDrop -> stats.copy(
            drops = stats.drops.plusCount(event.item, event.amount),
            kills = if (event.countsKill) stats.kills.plusCount(event.pest, 1) else stats.kills,
        )
        is Event.RareDrop -> stats.copy(drops = stats.drops.plusCount(event.item, event.amount))
    }

    fun recordSpray(stats: PestProfitStats, material: String, amount: Int): PestProfitStats =
        stats.copy(sprays = stats.sprays.plusCount(material, amount.toLong()))

    fun summarize(stats: PestProfitStats, price: (String) -> Double?): Summary = summarize(stats, price, price)

    fun summarize(stats: PestProfitStats, salePrice: (String) -> Double?, purchasePrice: (String) -> Double?): Summary {
        val lines = stats.drops.map { (item, amount) ->
            Line(item, amount, quote(item, amount, salePrice))
        }.sortedWith(compareByDescending<Line> { it.value ?: -1.0 }.thenByDescending { it.amount })
        val sprayCosts = stats.sprays.map { (material, amount) -> quote(material, amount, purchasePrice) }
        return Summary(
            lines = lines,
            kills = stats.kills.values.sum(),
            spraysUsed = stats.sprays.values.sum(),
            sprayCost = sprayCosts.sumOf { it ?: 0.0 },
            dropValue = lines.sumOf { it.value ?: 0.0 },
            unpriced = lines.count { it.value == null } + sprayCosts.count { it == null },
        )
    }

    private fun quote(item: String, amount: Long, price: (String) -> Double?): Double? =
        price(GardenSuiteLogic.bazaarId(item))?.takeIf { it.isFinite() && it > 0 }
            ?.times(amount)?.takeIf(Double::isFinite)

    private fun Map<String, Long>.plusCount(key: String, amount: Long): Map<String, Long> =
        this + (key to (this[key] ?: 0L) + amount)
}
