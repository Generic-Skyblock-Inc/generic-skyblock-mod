package dev.gsm.core.repo

import dev.gsm.util.JsonFiles

class NetworthPrices internal constructor(
    private val prices: Map<String, Double>,
    private val lowestListing: (String) -> Double? = { null },
    private val averageListing: (String) -> Double? = { null },
) {
    operator fun get(id: String): Double? {
        val sold = prices[id] ?: return null
        val listingId = NeuItemIds.fromSkyHelperId(id)
        val lowest = lowestListing(listingId) ?: return sold
        val average = averageListing(listingId) ?: return sold
        return sold.coerceIn(minOf(lowest, average), maxOf(lowest, average)).coerceAtMost(sold * MAX_LISTING_RAISE)
    }

    fun orZero(id: String): Double = get(id) ?: 0.0

    internal fun withListings(lowest: (String) -> Double?, average: NetworthPrices): NetworthPrices =
        NetworthPrices(prices, lowest, average.prices::get)

    internal fun toCache(): String = JsonFiles.compactJson.encodeToString(prices)

    companion object {
        private const val MAX_LISTING_RAISE = 10

        fun parse(content: String): NetworthPrices {
            val prices = JsonFiles.compactJson.decodeFromString<Map<String, Double?>>(content)
                .mapNotNull { (id, price) -> price?.takeIf { it.isFinite() && it > 0.0 }?.let { id to it } }.toMap()
            require(prices.isNotEmpty()) { "No net worth prices" }
            return NetworthPrices(prices)
        }
    }
}
