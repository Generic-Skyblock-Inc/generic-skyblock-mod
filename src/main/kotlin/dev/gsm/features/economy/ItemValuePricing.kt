package dev.gsm.features.economy

import dev.gsm.core.data.PriceService
import dev.gsm.core.repo.NeuIngredient
import dev.gsm.core.repo.NeuItemIds
import dev.gsm.util.JsonFiles
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

internal interface ItemPrices {
    fun price(id: String): Double?
    fun isBazaarItem(id: String): Boolean
    fun sellPrice(id: String): Double? = null
}

internal fun ItemPrices.basePrice(priceId: String): Double? =
    price(priceId) ?: priceId.substringBefore('+').takeIf { it != priceId }?.let(::price)

internal class MarketPrices(private val snapshot: PriceService.Snapshot) : ItemPrices {
    override fun price(id: String): Double? {
        if (id == NeuIngredient.COINS) return 1.0
        return NeuItemIds.marketCandidates(id).firstNotNullOfOrNull(::quote)
    }

    override fun isBazaarItem(id: String): Boolean = id in snapshot.bazaar

    override fun sellPrice(id: String): Double? = snapshot.bazaarSellQuote(id)

    private fun quote(id: String): Double? = EconomyPrices.buyCost(snapshot, id)
}

internal data class ItemValueRules(
    val alwaysActiveEnchants: Map<String, AlwaysActiveEnchant> = emptyMap(),
    val onlyTierOnePrices: Set<String> = emptySet(),
    val onlyTierFivePrices: Set<String> = emptySet(),
    val endcapEnchants: Map<String, List<EndcapEnchant>> = emptyMap(),
    val bookBundleAmounts: Map<String, Int> = emptyMap(),
    val stackingEnchants: Set<String> = emptySet(),
) {
    @Serializable
    data class AlwaysActiveEnchant(val level: Int, val items: Set<String> = emptySet())

    @Serializable
    data class EndcapEnchant(@SerialName("required_level") val requiredLevel: Int, @SerialName("endcap_item") val itemId: String)

    @Serializable
    private data class ItemsJson(
        @SerialName("value_calculation_data") val valueCalculationData: ValueCalculationJson,
        @SerialName("book_bundle_amount") val bookBundleAmount: Map<String, Int> = emptyMap(),
    )

    @Serializable
    private data class ValueCalculationJson(
        @SerialName("always_active_enchants") val alwaysActiveEnchants: Map<String, AlwaysActiveEnchant> = emptyMap(),
        @SerialName("only_tier_one_prices") val onlyTierOnePrices: Set<String> = emptySet(),
        @SerialName("only_tier_five_prices") val onlyTierFivePrices: Set<String> = emptySet(),
        @SerialName("endcap_enchants_new") val endcapEnchants: Map<String, List<EndcapEnchant>> = emptyMap(),
    )

    @Serializable
    private data class EnchantsJson(@SerialName("STACKING") val stacking: Map<String, StackingJson> = emptyMap())

    @Serializable
    private data class StackingJson(val nbtName: String? = null)

    fun withStackingEnchants(names: Set<String>): ItemValueRules = copy(stackingEnchants = names)

    companion object {
        val NONE = ItemValueRules()

        fun parseItems(content: String): ItemValueRules {
            val root = JsonFiles.compactJson.decodeFromString<ItemsJson>(content)
            val data = root.valueCalculationData
            return ItemValueRules(
                alwaysActiveEnchants = data.alwaysActiveEnchants,
                onlyTierOnePrices = data.onlyTierOnePrices,
                onlyTierFivePrices = data.onlyTierFivePrices,
                endcapEnchants = data.endcapEnchants,
                bookBundleAmounts = root.bookBundleAmount,
            )
        }

        fun parseStackingEnchants(content: String): Set<String> {
            val names = JsonFiles.compactJson.decodeFromString<EnchantsJson>(content).stacking
                .map { (key, enchant) -> enchant.nbtName?.takeIf(String::isNotBlank) ?: key }
                .toSet()
            require(names.isNotEmpty()) { "No stacking enchants" }
            return names
        }
    }
}
