package dev.gsm.core.skyblock

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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
    )

    private data class Cached(val components: DataComponentMap, val metadata: Metadata)

    private val cache = Collections.synchronizedMap(WeakHashMap<ItemStack, Cached>())
    private val empty = Metadata(null, null, "", emptyList(), null, 0, null, null, false)
    private val rarity = Regex("""^(?:Rarity: )?(?:a )?(?:SHINY )?(VERY SPECIAL|UNOBTAINABLE|COMMON|UNCOMMON|RARE|EPIC|LEGENDARY|MYTHIC|DIVINE|SPECIAL|ULTIMATE|ADMIN)(?:\s+[A-Z0-9][A-Z0-9 _’'/-]*?)?(?: a)?(?:\s+\(ID [A-Z]\d+\))?$""")
    private val notRarity = Regex("""^RARE CROPS?$""")
    private val masterStars = "➊➋➌➍➎"
    private val petTiers = listOf("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC", "DIVINE",
        "SPECIAL", "VERY_SPECIAL", "ULTIMATE")
    private val petJson = Json { ignoreUnknownKeys = true }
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
        val tier = petTiers.indexOf(rarity.uppercase().replace(' ', '_').replace("SUPREME", "DIVINE"))
        return if (tier >= 0 && type.isNotBlank()) "${type.uppercase()};$tier" else null
    }

    fun metadata(stack: ItemStack): Metadata {
        if (stack.isEmpty) return empty
        cache[stack]?.let {
            if (it.components == stack.components || (it.components === stack.prototype && stack.componentsPatch.isEmpty)) {
                return it.metadata
            }
        }
        val custom = stack.get(DataComponents.CUSTOM_DATA)?.copyTag()
        val name = stack.hoverName.string
        val lore = stack.get(DataComponents.LORE)?.lines()?.map { it.string }.orEmpty()
        val upgrade = custom?.getInt("upgrade_level")?.orElse(null)
        val dungeonLevel = custom?.getInt("dungeon_item_level")?.orElse(null)
        val masterIndex = masterStars.indexOfLast { it in name }
        val displayStars = if (masterIndex >= 0) masterIndex + 6 else name.count { it == '✪' }
        val id = custom?.getString("id")?.orElse(null)?.takeIf(String::isNotBlank)
        val pet = if (id == "PET") custom.getString("petInfo").orElse(null)?.let(::readPet) else null
        val stars = upgrade ?: dungeonLevel ?: displayStars
        val metadata = Metadata(
            id = id,
            marketId = when (id) {
                "ENCHANTED_BOOK" -> custom.singleLevel("enchantments")?.let { (name, level) -> "ENCHANTMENT_${name}_$level" }
                "ATTRIBUTE_SHARD" -> shardBazaarId(name)
                "PET" -> pet?.let { petMarketId(it.type, it.tier) }
                else -> id
            },
            displayName = name,
            lore = lore,
            rarity = lore.asReversed().firstNotNullOfOrNull(::readRarity) ?: pet?.tier?.uppercase()?.replace('_', ' '),
            stars = stars,
            upgradeLevel = upgrade,
            dungeonItemLevel = dungeonLevel,
            isUpgraded = stars > 0 || (custom?.getInt("rarity_upgrades")?.orElse(0) ?: 0) > 0 ||
                (custom?.getInt("hot_potato_count")?.orElse(0) ?: 0) > 0 || !pet?.heldItem.isNullOrBlank(),
            uuid = custom?.getString("uuid")?.orElse(null)?.takeIf(String::isNotBlank),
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

    private fun readPet(text: String): PetInfo? = try {
        petJson.decodeFromString<PetInfo>(text)
    } catch (_: IllegalArgumentException) {
        null
    }
}
