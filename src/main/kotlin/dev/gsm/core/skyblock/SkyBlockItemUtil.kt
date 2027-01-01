package dev.gsm.core.skyblock

import dev.gsm.util.JsonFiles
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import net.minecraft.core.component.DataComponentMap
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.item.ItemStack
import java.util.Collections
import java.util.WeakHashMap

object SkyBlockItemUtil {
    data class Metadata(
        val id: String?,
        val marketId: String?,
        val displayName: String,
        val lore: List<String>,
        val rarity: String?,
        val stars: Int,
        val upgradeLevel: Int?,
        val dungeonItemLevel: Int?,
        val isUpgraded: Boolean,
        val uuid: String? = null,
        val priceId: String? = marketId,
        val recombobulated: Boolean = false,
    )

    private data class Cached(val components: DataComponentMap, val metadata: Metadata)

    private val cache = Collections.synchronizedMap(WeakHashMap<ItemStack, Cached>())
    private val empty = Metadata(null, null, "", emptyList(), null, 0, null, null, false)
    private val rarity = Regex("""^(?:Rarity: )?(?:a )?(?:SHINY )?(${SkyBlockRarity.LABEL_PATTERN})(?:\s+[A-Z0-9][A-Z0-9 _’'/-]*?)?(?: a)?(?:\s+\(ID [A-Z]\d+\))?$""")
    private val notRarity = Regex("""^RARE CROPS?$""")
    private val petLevel = Regex("""\[Lvl (\d{1,3})]""")
    private val petPriceLevels = listOf(200, 100)
    private val masterStars = "➊➋➌➍➎"
    private val shardItemName = Regex("""^(?:BUY |SELL )?(.+?)(?: Shard(?: x[\d,]+)?)?$""")
    private val renamedShardBazaarIds = mapOf(
        "Bogged" to "SHARD_SEA_ARCHER", "Lotusfish" to "SHARD_LOTUS_FISH", "Inkling" to "SHARD_NIGHT_SQUID",
        "Loch Emperor" to "SHARD_SEA_EMPEROR", "Inferno Demonlord" to "SHARD_BURNINGSOUL",
        "End Stone Protector" to "SHARD_ENDSTONE_PROTECTOR", "Cinderbat" to "SHARD_CINDER_BAT", "Beetle" to "SHARD_CROPEETLE",
        "Abyssal Lanternfish" to "SHARD_ABYSSAL_LANTERN", "Seashine" to "SHARD_SEA_SHINE", "Wither Spectre" to "SHARD_WITHER_SPECTER",
        "Field Mouse" to "SHARD_PEST", "Zealot Bruiser" to "SHARD_BRUISER", "Stridersurfer" to "SHARD_STRIDER_SURFER",
        "Earthworm" to "SHARD_TERMITE", "Flipflopper" to "SHARD_FLIP_FLOPPER", "Packrat" to "SHARD_PACKRAT_SKULL",
    )

    @Serializable
    private data class PetInfo(val type: String, val tier: String, val heldItem: String? = null)

    internal fun petMarketId(type: String, rarity: String): String? {
        val tier = SkyBlockRarity.ofName(rarity.uppercase().replace(' ', '_').replace("SUPREME", "DIVINE"))
            ?.takeIf { it <= SkyBlockRarity.ULTIMATE }
        return if (tier != null && type.isNotBlank()) "${type.uppercase()};${tier.ordinal}" else null
    }

    internal fun petPriceId(marketId: String, level: Int): String =
        petPriceLevels.firstOrNull { level >= it }?.let { "$marketId+$it" } ?: marketId

    fun metadata(stack: ItemStack): Metadata {
        if (stack.isEmpty) return empty
        cache[stack]?.let {
            if (it.components == stack.components || (it.components === stack.prototype && stack.componentsPatch.isEmpty)) {
                return it.metadata
            }
        }
        val custom = SkyBlockItemData.tag(stack)
        val name = stack.hoverName.string
        val lore = stack.get(DataComponents.LORE)?.lines()?.map { it.string }.orEmpty()
        val upgrade = custom?.getInt("upgrade_level")?.orElse(null)
        val dungeonLevel = custom?.getInt("dungeon_item_level")?.orElse(null)
        val masterIndex = masterStars.indexOfLast { it in name }
        val displayStars = if (masterIndex >= 0) masterIndex + 6 else name.count { it == '✪' }
        val id = custom?.let(SkyBlockItemData::id)
        val pet = if (id == "PET") custom?.let(SkyBlockItemData::petInfo)?.let(::readPet) else null
        val stars = upgrade ?: dungeonLevel ?: displayStars
        val marketId = when (id) {
            "ENCHANTED_BOOK" -> custom.singleLevel("enchantments")?.let { (name, level) -> "ENCHANTMENT_${name}_$level" }
            "ATTRIBUTE_SHARD" -> shardBazaarId(name)
            "PET" -> pet?.let { petMarketId(it.type, it.tier) }
            else -> id
        }
        val level = if (pet != null) readPetLevel(name) ?: lore.firstNotNullOfOrNull(::readPetLevel) else null
        val recombobulated = (custom?.getInt("rarity_upgrades")?.orElse(0) ?: 0) > 0
        val metadata = Metadata(
            id = id,
            marketId = marketId,
            displayName = name,
            lore = lore,
            rarity = lore.asReversed().firstNotNullOfOrNull(::readRarity) ?: pet?.tier?.uppercase()?.replace('_', ' '),
            stars = stars,
            upgradeLevel = upgrade,
            dungeonItemLevel = dungeonLevel,
            isUpgraded = stars > 0 || recombobulated ||
                (custom?.getInt("hot_potato_count")?.orElse(0) ?: 0) > 0 || !pet?.heldItem.isNullOrBlank(),
            uuid = custom?.getString("uuid")?.orElse(null)?.takeIf(String::isNotBlank),
            priceId = if (marketId != null && level != null) petPriceId(marketId, level) else marketId,
            recombobulated = recombobulated,
        )
        cache[stack] = Cached(stack.immutableComponents(), metadata)
        return metadata
    }

    fun shardBazaarId(itemName: String): String? {
        val shard = shardItemName.matchEntire(stripFormatting(itemName).trim())?.groupValues?.get(1) ?: return null
        renamedShardBazaarIds[shard]?.let { return it }
        return SkyBlockNumbers.normalizeItemId(shard).takeIf(String::isNotEmpty)?.let { "SHARD_$it" }
    }

    private fun readRarity(line: String): String? {
        val text = stripFormatting(line).trim()
        if (notRarity.matches(text)) return null
        return rarity.find(text)?.groupValues?.get(1)
    }

    private fun CompoundTag?.singleLevel(key: String): Pair<String, Int>? {
        val levels = this?.getCompound(key)?.orElse(null) ?: return null
        val name = levels.keySet().singleOrNull()?.takeIf(String::isNotBlank) ?: return null
        val level = levels.getInt(name).orElse(0)
        return if (level > 0) name.uppercase() to level else null
    }

    private fun readPetLevel(line: String): Int? = petLevel.find(line)?.groupValues?.get(1)?.toInt()

    private fun readPet(text: String): PetInfo? = try {
        JsonFiles.compactJson.decodeFromString<PetInfo>(text)
    } catch (_: IllegalArgumentException) {
        null
    }
}
