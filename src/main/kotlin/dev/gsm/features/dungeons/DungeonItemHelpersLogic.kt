package dev.gsm.features.dungeons

import dev.gsm.core.skyblock.SkyBlockItemUtil.Metadata
import dev.gsm.util.stripFormatting
import net.minecraft.nbt.CompoundTag

internal data class DungeonItemOrigin(val quality: Int, val tier: Int?) {
    val maxQuality: Boolean get() = quality == DungeonItemHelpersLogic.MAX_QUALITY
}

internal object DungeonItemHelpersLogic {
    const val MAX_QUALITY = 50
    private val tierFloors = listOf("e", "f1", "f2", "f3", "f4/m1", "f5/m2", "f6/m3", "f7/m4", "m5", "m6", "m7")
    private const val SALVAGE_TITLE_PREFIX = "Salvage Items"
    private val sellScreenTitles = setOf("Ophelia", "Booster Cookie")
    private val dungeonRarityLine = Regex("""^[A-Z ]*\bDUNGEON\b(?! ITEM\b)[A-Z ]*$""")
    private val sellableIds = setOf("DEFUSE_KIT", "TRAINING_WEIGHTS", "DUNGEON_LORE_PAPER", "REVIVE_STONE")
    private const val SELLABLE_POTION_ID = "POTION"
    private const val SELLABLE_POTION_NAME = "Healing VIII Splash Potion"
    private const val KEEP_QUALITY_ABOVE_PERCENT = 10

    fun isSalvageScreen(title: String): Boolean = title.startsWith(SALVAGE_TITLE_PREFIX)

    fun isSellScreen(title: String): Boolean = title in sellScreenTitles

    fun isDungeonItem(item: Metadata): Boolean =
        item.id != null && item.lore.any { dungeonRarityLine.matches(stripFormatting(it).trim()) }

    fun shouldSalvage(item: Metadata, customData: CompoundTag?, price: Double?, maxPrice: Double): Boolean {
        if (!isDungeonItem(item) || item.stars > 0 || item.isUpgraded || hasKeptModifiers(customData)) return false
        return price != null && price > 0.0 && price < maxPrice
    }

    private fun hasKeptModifiers(customData: CompoundTag?): Boolean {
        val data = customData ?: return false
        return data.getCompound("enchantments").map { !it.isEmpty }.orElse(false) ||
            data.getCompound("gems").map { !it.isEmpty }.orElse(false) ||
            data.getInt("baseStatBoostPercentage").orElse(0) > KEEP_QUALITY_ABOVE_PERCENT ||
            data.getString("dye_item").map(String::isNotBlank).orElse(false) ||
            data.getString("skin").map(String::isNotBlank).orElse(false) ||
            data.getBoolean("is_shiny").orElse(false)
    }

    fun isSellable(item: Metadata): Boolean {
        val id = item.id ?: return false
        if (id in sellableIds) return true
        return id == SELLABLE_POTION_ID && SELLABLE_POTION_NAME in stripFormatting(item.displayName)
    }

    fun origin(customData: CompoundTag): DungeonItemOrigin? {
        val quality = customData.getInt("baseStatBoostPercentage").orElse(null) ?: return null
        return DungeonItemOrigin(quality, customData.getInt("item_tier").orElse(null))
    }

    fun originLine(origin: DungeonItemOrigin): String = listOfNotNull(
        "quality: ${origin.quality}/$MAX_QUALITY",
        origin.tier?.let { "floor: ${tierFloors.getOrNull(it) ?: "tier $it"}" },
    ).joinToString(" · ")
}
