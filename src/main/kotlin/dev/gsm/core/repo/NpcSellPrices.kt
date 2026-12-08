package dev.gsm.core.repo

import dev.gsm.util.JsonFiles
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

class NpcSellPrices internal constructor(private val prices: Map<String, Double>) {
    fun price(id: String): Double? = prices[id]

    internal fun toCache(): String = JsonFiles.compactJson.encodeToString<Map<String, Double>>(prices.toSortedMap())

    @Serializable
    private data class ItemsJson(val success: Boolean = false, val items: List<ItemJson> = emptyList())

    @Serializable
    private data class ItemJson(val id: String = "", @SerialName("npc_sell_price") val npcSellPrice: Double? = null)

    companion object {
        fun parse(content: String): NpcSellPrices {
            val root = JsonFiles.compactJson.decodeFromString<ItemsJson>(content)
            require(root.success) { "Hypixel items response failed" }
            return of(root.items.map { it.id to it.npcSellPrice })
        }

        internal fun fromCache(content: String): NpcSellPrices =
            of(JsonFiles.compactJson.decodeFromString<Map<String, Double>>(content).toList())

        private fun of(entries: List<Pair<String, Double?>>): NpcSellPrices {
            val prices = entries.mapNotNull { (id, price) -> price?.takeIf { id.isNotBlank() && it.isFinite() && it > 0.0 }?.let { id to it } }.toMap()
            require(prices.isNotEmpty()) { "No NPC sell prices" }
            return NpcSellPrices(prices)
        }
    }
}
