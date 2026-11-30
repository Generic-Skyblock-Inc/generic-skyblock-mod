package dev.gsm.features.farming

import dev.gsm.core.data.PriceService.BazaarPrice
import dev.gsm.features.farming.GardenSuiteLogic.Crop

internal object CropMoneyLogic {
    enum class PriceSource(val label: String) { SELL_OFFER("sell offer"), INSTANT_SELL("instant sell"), NPC("npc") }

    class Prices(val source: PriceSource, private val bazaar: (String) -> BazaarPrice?, private val npc: (String) -> Double?) {
        fun of(id: String): Double? = when (source) {
            PriceSource.SELL_OFFER -> bazaar(id)?.buyPrice
            PriceSource.INSTANT_SELL -> bazaar(id)?.sellPrice
            PriceSource.NPC -> npc(id)
        }?.takeIf { it.isFinite() && it > 0 }
    }

    data class Product(val id: String, val units: Int)

    data class CropMoney(val crop: Crop, val cropsPerHour: Double, val cropCoins: Double?, val byProductCoins: Double) {
        val total: Double? get() = cropCoins?.plus(byProductCoins)
    }

    private const val COMPACT = 160
    private const val SEEDS_PER_BLOCK = 1.5
    private val seeds = listOf(Product("SEEDS", 1), Product("ENCHANTED_SEEDS", COMPACT), Product("BOX_OF_SEEDS", COMPACT * COMPACT))
    private val brownMushrooms = listOf(
        Product("BROWN_MUSHROOM", 1), Product("ENCHANTED_BROWN_MUSHROOM", COMPACT), Product("ENCHANTED_HUGE_MUSHROOM_1", COMPACT * COMPACT),
    )

    fun products(crop: Crop): List<Product> =
        listOf(Product(crop.marketId, 1), Product(crop.enchantedId, COMPACT), Product(crop.compactedId, COMPACT * COMPACT))

    fun bestUnitPrice(products: List<Product>, prices: Prices): Double? =
        products.mapNotNull { product -> prices.of(product.id)?.div(product.units) }.maxOrNull()

    fun cropUnitPrice(crop: Crop, prices: Prices): Double? {
        val primary = bestUnitPrice(products(crop), prices)
        if (crop != Crop.MUSHROOM) return primary
        val brown = bestUnitPrice(brownMushrooms, prices)
        return listOfNotNull(primary, brown).takeIf { it.isNotEmpty() }?.average()
    }

    fun seedsPerHour(wheatPerHour: Double, fortune: Double?): Double? {
        val multiplier = fortune?.let { 1 + it / 100 }?.takeIf { it > 0 } ?: return null
        return (wheatPerHour * SEEDS_PER_BLOCK - wheatPerHour / multiplier).coerceAtLeast(0.0)
    }

    fun money(
        crop: Crop,
        cropsPerHour: Double,
        prices: Prices,
        fortune: Double?,
        rareDropsPerHour: Map<String, Double>,
        rarePrice: (String) -> Double?,
    ): CropMoney {
        val seedCoins = if (crop == Crop.WHEAT) {
            val perHour = seedsPerHour(cropsPerHour, fortune)
            val price = bestUnitPrice(seeds, prices)
            if (perHour != null && price != null) perHour * price else 0.0
        } else 0.0
        val rareCoins = rareDropsPerHour.entries.sumOf { (name, perHour) -> (rarePrice(name) ?: 0.0) * perHour }
        return CropMoney(crop, cropsPerHour, cropUnitPrice(crop, prices)?.times(cropsPerHour), seedCoins + rareCoins)
    }

    fun rank(entries: List<CropMoney>): List<CropMoney> =
        entries.filter { it.total != null }.sortedByDescending { it.total }
}
