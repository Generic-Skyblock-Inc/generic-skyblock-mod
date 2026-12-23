package dev.gsm.core.repo

import dev.gsm.util.JsonFiles
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale

class HypixelItemMeta internal constructor(
    private val motesPrices: Map<String, Double>,
    private val armorColors: Map<String, String>,
    private val fixedRarity: Set<String>,
) {
    fun motesPrice(id: String): Double? = motesPrices[id]

    fun armorColorHex(id: String): String? = armorColors[id]

    fun canRecombobulate(id: String): Boolean = id !in fixedRarity

    internal fun toCache(): String = JsonFiles.compactJson.encodeToString(
        CacheJson(motesPrices.toSortedMap(), armorColors.toSortedMap(), fixedRarity.sorted()),
    )

    @Serializable
    private data class CacheJson(
        val motes: Map<String, Double> = emptyMap(),
        val colors: Map<String, String> = emptyMap(),
        val fixedRarity: List<String>,
    )

    @Serializable
    private data class ItemsJson(val success: Boolean = false, val items: List<ItemJson> = emptyList())

    @Serializable
    private data class ItemJson(
        val id: String = "",
        @SerialName("motes_sell_price") val motesSellPrice: Double? = null,
        val color: String? = null,
        @SerialName("can_recombobulate") val canRecombobulate: Boolean? = null,
    )

    companion object {
        fun parse(content: String): HypixelItemMeta {
            val root = JsonFiles.compactJson.decodeFromString<ItemsJson>(content)
            require(root.success) { "Hypixel items response failed" }
            val motes = HashMap<String, Double>()
            val colors = HashMap<String, String>()
            for (item in root.items) {
                if (item.id.isBlank()) continue
                item.motesSellPrice?.takeIf { it.isFinite() && it > 0.0 }?.let { motes[item.id] = it }
                item.color?.let(::parseRgbHex)?.let { colors[item.id] = it }
            }
            require(motes.isNotEmpty() || colors.isNotEmpty()) { "No Hypixel item metadata" }
            val fixedRarity = root.items.filter { it.canRecombobulate == false }.mapTo(HashSet()) { it.id }
            return HypixelItemMeta(motes, colors, fixedRarity)
        }

        internal fun fromCache(content: String): HypixelItemMeta {
            val cached = JsonFiles.compactJson.decodeFromString<CacheJson>(content)
            val motes = cached.motes.filter { (id, price) -> id.isNotBlank() && price.isFinite() && price > 0.0 }
            val colors = cached.colors.filter { (id, hex) -> id.isNotBlank() && hex.length == 6 && hex.all { it in "0123456789ABCDEFabcdef" } }
                .mapValues { (_, hex) -> hex.uppercase(Locale.ROOT) }
            require(motes.isNotEmpty() || colors.isNotEmpty()) { "No Hypixel item metadata" }
            return HypixelItemMeta(motes, colors, cached.fixedRarity.toSet())
        }

        internal fun parseRgbHex(raw: String): String? {
            val parts = raw.split(',')
            if (parts.size != 3) return null
            val r = parts[0].trim().toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            val g = parts[1].trim().toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            val b = parts[2].trim().toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            return String.format(Locale.ROOT, "%02X%02X%02X", r, g, b)
        }
    }
}
