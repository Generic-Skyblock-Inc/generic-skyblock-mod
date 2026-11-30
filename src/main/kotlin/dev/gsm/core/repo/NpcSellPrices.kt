package dev.gsm.core.repo

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

class NpcSellPrices internal constructor(private val prices: Map<String, Double>) {
    fun price(id: String): Double? = prices[id]

    @Serializable
    private data class ItemsJson(val success: Boolean = false, val items: List<ItemJson> = emptyList())

    @Serializable
    private data class ItemJson(val id: String = "", @SerialName("npc_sell_price") val npcSellPrice: Double? = null)

    companion object {
        fun parse(content: String): NpcSellPrices {
            val root = SkyHanniRepo.json.decodeFromString<ItemsJson>(content)
            require(root.success) { "Hypixel items response failed" }
            val prices = root.items.mapNotNull { item ->
                item.npcSellPrice?.takeIf { item.id.isNotBlank() && it.isFinite() && it > 0.0 }?.let { item.id to it }
            }.toMap()
            require(prices.isNotEmpty()) { "No NPC sell prices" }
            return NpcSellPrices(prices)
        }
    }
}
