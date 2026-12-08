package dev.gsm.features.dungeons

import dev.gsm.core.data.AvgBinWindow
import dev.gsm.core.data.PriceService
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import java.util.Locale

internal object ChestProfitCalculator {
    data class Reward(val name: String, val marketId: String?, val count: Int, val lore: List<String> = emptyList())
    data class Cost(val coins: Long, val keys: Int)
    data class RewardValue(val name: String, val id: String?, val count: Int, val coins: Double?)
    data class Profit(val gross: Double, val cost: Double, val estimated: Boolean) {
        val net: Double get() = gross - cost
    }

    enum class Reroll { AVAILABLE, USED }

    enum class BinPricing(val label: String, val window: AvgBinWindow?) {
        LOWEST("lowest bin", null),
        AVG_1D("avg bin 1d", AvgBinWindow.ONE_DAY),
        AVG_3D("avg bin 3d", AvgBinWindow.THREE_DAYS),
        AVG_7D("avg bin 7d", AvgBinWindow.SEVEN_DAYS),
        ;

        companion object {
            fun fromLabel(label: String): BinPricing = entries.first { it.label == label }
        }
    }

    const val KISMET_ID = "KISMET_FEATHER"
    const val CHEST_KEY_ID = "DUNGEON_CHEST_KEY"

    private const val ESSENCE_PREFIX = "ESSENCE_"

    private val coinCost = Regex("""([\d,]+) Coins""")
    private val keyCost = Regex("""(?:Requires a )?Dungeon Chest Key(?: x([\d,]+))?""")
    private val essence = Regex("""([A-Za-z]+) Essence(?: x([\d,]+))?""")
    private val quantitySuffix = Regex(""" x[\d,]+$""")

    fun openCost(lore: List<String>, freeChest: Boolean): Cost? {
        var coins: Long? = null
        var keys = 0
        for (raw in lore) {
            val row = stripFormatting(raw).trim()
            coinCost.matchEntire(row)?.let {
                coins = SkyBlockNumbers.parseGroupedLong(it.groupValues[1]) ?: return null
            }
            if (row.equals("Free", true)) coins = 0
            keyCost.matchEntire(row)?.let {
                val count = SkyBlockNumbers.parseGroupedInt(it.groupValues[1].ifEmpty { "1" }) ?: return null
                keys = maxOf(keys, count)
            }
        }
        if (coins == null && !freeChest && keys == 0) return null
        return Cost(coins ?: 0, keys)
    }

    fun rerollState(name: String, lore: List<String>): Reroll? {
        if (stripFormatting(name).trim() != "Reroll Chest") return null
        val lines = lore.map { stripFormatting(it).trim() }
        return when {
            lines.any { it == "You already rerolled a chest!" } -> Reroll.USED
            lines.any { it == "Click to reroll this chest!" } -> Reroll.AVAILABLE
            else -> null
        }
    }

    fun rerollWorthIt(net: Double, kismetPrice: Double, expectedRollProfit: Double): Boolean =
        expectedRollProfit - kismetPrice > net

    fun withAverageBin(snapshot: PriceService.Snapshot, averages: Map<String, Double>): PriceService.Snapshot =
        if (averages.isEmpty()) snapshot else snapshot.copy(lowestBin = snapshot.lowestBin + averages)

    fun pricing(countEssence: Boolean, price: (String) -> Double?): (String) -> Double? =
        if (countEssence) price else { id -> if (id.startsWith(ESSENCE_PREFIX)) 0.0 else price(id) }

    fun calculate(rewards: Iterable<Reward>, cost: Cost, price: (String) -> Double?): Profit =
        total(rewards.map { value(it, price) }, cost, price)

    fun value(reward: Reward, price: (String) -> Double?): RewardValue {
        val essence = findEssence(reward)
        val id = essence?.first ?: reward.marketId
        val count = essence?.second ?: reward.count
        val name = stripFormatting(reward.name).trim().replace(quantitySuffix, "")
        return RewardValue(name, id, count, id?.let(price)?.let { it * count })
    }

    fun total(values: List<RewardValue>, cost: Cost, price: (String) -> Double?): Profit {
        val keyQuote = if (cost.keys == 0) 0.0 else price(CHEST_KEY_ID)
        val estimated = keyQuote == null || values.any { it.coins == null }
        return Profit(values.sumOf { it.coins ?: 0.0 }, cost.coins + cost.keys * (keyQuote ?: 0.0), estimated)
    }

    private fun findEssence(reward: Reward): Pair<String, Int>? {
        val name = essence.matchEntire(stripFormatting(reward.name).trim())
        val lore = if (reward.marketId == null || reward.marketId.startsWith(ESSENCE_PREFIX)) {
            reward.lore.firstNotNullOfOrNull { essence.matchEntire(stripFormatting(it).trim()) }
        } else null
        val match = when {
            name?.groups?.get(2) != null -> name
            lore?.groups?.get(2) != null -> lore
            else -> name ?: lore ?: return null
        }
        val type = match.groupValues[1].uppercase(Locale.ROOT)
        val count = match.groups[2]?.value?.let(SkyBlockNumbers::parseGroupedInt) ?: reward.count
        return "$ESSENCE_PREFIX$type" to count
    }
}
