package dev.gsm.core.repo

import dev.gsm.util.JsonFiles
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class UpgradeCost(
    @SerialName("essence_type") val essence: String? = null,
    @SerialName("item_id") val item: String? = null,
    val amount: Double = 0.0,
    val coins: Double = 0.0,
)

@Serializable
data class GemstoneSlot(@SerialName("slot_type") val type: String = "", val costs: List<UpgradeCost>? = null)

@Serializable
data class ItemPrestige(val costs: List<UpgradeCost> = emptyList())

@Serializable
data class ItemUpgrades(
    val id: String = "",
    val category: String? = null,
    @SerialName("upgrade_costs") val stars: List<List<UpgradeCost>> = emptyList(),
    @SerialName("gemstone_slots") val gemstoneSlots: List<GemstoneSlot> = emptyList(),
    val prestige: ItemPrestige? = null,
)

class HypixelItemUpgrades internal constructor(private val items: Map<String, ItemUpgrades>) {
    operator fun get(id: String): ItemUpgrades? = items[id]

    internal fun toCache(): String = JsonFiles.compactJson.encodeToString(ItemsJson(true, items.values.toList()))

    @Serializable
    private data class ItemsJson(val success: Boolean = false, val items: List<ItemUpgrades> = emptyList())

    companion object {
        fun parse(content: String): HypixelItemUpgrades {
            val root = JsonFiles.compactJson.decodeFromString<ItemsJson>(content)
            require(root.success) { "Hypixel items response failed" }
            val items = root.items.filter { it.id.isNotBlank() }.associateBy { it.id }
            require(items.isNotEmpty()) { "No Hypixel item upgrades" }
            return HypixelItemUpgrades(items)
        }
    }
}
