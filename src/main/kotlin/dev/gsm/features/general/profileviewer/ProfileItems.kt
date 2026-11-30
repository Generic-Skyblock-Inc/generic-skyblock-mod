package dev.gsm.features.general.profileviewer

import com.google.common.collect.ImmutableMultimap
import com.mojang.authlib.GameProfile
import com.mojang.authlib.properties.Property
import com.mojang.authlib.properties.PropertyMap
import dev.gsm.core.repo.NeuPetLeveling
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.CraftCostCalculator
import dev.gsm.features.economy.ItemModifiers
import dev.gsm.features.economy.ItemPrices
import dev.gsm.features.economy.ItemValueEstimator
import dev.gsm.features.economy.ItemValueRules
import dev.gsm.features.general.itemlist.RepoItemStacks
import dev.gsm.util.formatCoins
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.item.component.DyedItemColor
import net.minecraft.world.item.component.ItemLore
import net.minecraft.world.item.component.ResolvableProfile
import java.util.Locale
import java.util.UUID

internal object ProfileItemStacks {
    private const val TEXTURES = "textures"

    fun stack(item: LegacyItem, index: NeuRepoIndex?): ItemStack {
        val repoId = repoId(item)
        val stack = when {
            index != null && repoId != null && index.item(repoId) != null -> RepoItemStacks.stack(index, repoId).copyWithCount(item.count)
            item.skullTexture != null -> ItemStack(Items.PLAYER_HEAD, item.count)
            else -> ItemStack(Items.BARRIER, item.count)
        }
        stack.set(DataComponents.CUSTOM_NAME, plain(item.name))
        stack.set(DataComponents.LORE, ItemLore(item.lore.map(::plain)))
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(item.extra))
        if (item.skullTexture != null && stack.`is`(Items.PLAYER_HEAD)) stack.set(DataComponents.PROFILE, profile(item.skullTexture))
        if (item.color != null) stack.set(DataComponents.DYED_COLOR, DyedItemColor(item.color))
        if (item.glint) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true)
        return stack
    }

    fun pet(pet: PetStats, level: LevelProgress?, index: NeuRepoIndex?): ItemStack {
        val repoId = SkyBlockItemUtil.petMarketId(pet.type, pet.tier)
        val stack = if (index != null && repoId != null && index.item(repoId) != null) RepoItemStacks.stack(index, repoId).copy()
        else ItemStack(Items.BONE)
        val rarity = pet.tier.lowercase().replace('_', ' ')
        val levelText = level?.let { "[lvl ${it.level}] " }.orEmpty()
        stack.set(DataComponents.CUSTOM_NAME, plain("${ProfileText.rarityColor(pet.tier)}$levelText${ProfileText.titleCase(pet.type)}"))
        stack.set(DataComponents.LORE, ItemLore(buildList {
            add(plain("§7$rarity"))
            add(plain("§7xp §f${formatCoins(pet.xp)}"))
            if (level != null && !level.maxed) add(plain("§7progress §f${ProfileText.percent(level.progress)}"))
            pet.heldItem?.let { add(plain("§7held §f${ProfileText.titleCase(it.removePrefix("PET_ITEM_"))}")) }
            pet.skin?.let { add(plain("§7skin §f${ProfileText.titleCase(it)}")) }
            if (pet.active) add(plain("§aactive"))
        }))
        if (pet.active) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true)
        return stack
    }

    fun petLevel(pet: PetStats, leveling: NeuPetLeveling?): LevelProgress? =
        leveling?.takeIf { it.levels.isNotEmpty() }?.let { ProfileLeveling.pet(pet.type, pet.tier, pet.xp, it) }

    internal fun repoId(item: LegacyItem): String? {
        val id = item.skyBlockId ?: return null
        if (id != "PET") return id
        val info = item.extra.getString("petInfo").orElse(null) ?: return id
        val json = try {
            Json.parseToJsonElement(info) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        } ?: return id
        val type = (json["type"] as? JsonPrimitive)?.contentOrNull ?: return id
        val tier = (json["tier"] as? JsonPrimitive)?.contentOrNull ?: return id
        return SkyBlockItemUtil.petMarketId(type, tier) ?: id
    }

    private fun plain(text: String): Component = Component.literal(text).withStyle { it.withItalic(false) }

    private fun profile(texture: String): ResolvableProfile {
        val properties = PropertyMap(ImmutableMultimap.of(TEXTURES, Property(TEXTURES, texture)))
        return ResolvableProfile.createResolved(GameProfile(UUID.nameUUIDFromBytes(texture.toByteArray()), "", properties))
    }
}

internal data class NetworthLine(val label: String, val coins: Double)

internal data class Networth(val lines: List<NetworthLine>) {
    val total: Double get() = lines.sumOf { it.coins }
}

internal class ProfileNetworth(private val prices: ItemPrices, repo: NeuRepoIndex?, rules: ItemValueRules) {
    private val craftCosts = repo?.let { CraftCostCalculator(it, prices) }
    private val estimator = ItemValueEstimator(prices, repo, rules) { craftCosts?.craftCost(it) }

    fun itemValue(stack: ItemStack): Double {
        if (stack.isEmpty) return 0.0
        val metadata = SkyBlockItemUtil.metadata(stack)
        val id = metadata.id ?: return 0.0
        val marketId = metadata.marketId ?: id
        val custom = stack.get(DataComponents.CUSTOM_DATA)?.copyTag()
        val modifiers = custom?.let { ItemModifiers.read(it, marketId, metadata.rarity, metadata.lore) }
        val unit = modifiers?.let { estimator.estimate(it).total } ?: prices.price(marketId) ?: 0.0
        return unit * stack.count
    }

    fun petValue(pet: PetStats): Double {
        val base = SkyBlockItemUtil.petMarketId(pet.type, pet.tier)?.let(prices::price) ?: 0.0
        val held = pet.heldItem?.let(prices::price) ?: 0.0
        return base + held
    }

    fun sacksValue(sacks: Map<String, Long>): Double = sacks.entries.sumOf { (id, count) -> (prices.price(id) ?: 0.0) * count }

    fun summarize(
        purse: Double?, bank: Double?, inventories: Map<InventoryKind, List<ItemStack>>, pets: List<PetStats>, sacks: Map<String, Long>,
    ): Networth = Networth(buildList {
        purse?.let { add(NetworthLine("purse", it)) }
        bank?.let { add(NetworthLine("bank", it)) }
        for ((kind, stacks) in inventories) add(NetworthLine(kind.label, stacks.sumOf(::itemValue)))
        if (pets.isNotEmpty()) add(NetworthLine("pets", pets.sumOf(::petValue)))
        if (sacks.isNotEmpty()) add(NetworthLine("sacks", sacksValue(sacks)))
    })
}

internal object ProfileText {
    private val rarityColors = mapOf(
        "COMMON" to "§f", "UNCOMMON" to "§a", "RARE" to "§9", "EPIC" to "§5", "LEGENDARY" to "§6",
        "MYTHIC" to "§d", "DIVINE" to "§b", "SPECIAL" to "§c", "VERY_SPECIAL" to "§c",
    )

    fun rarityColor(tier: String): String = rarityColors[tier.uppercase()] ?: "§f"

    fun titleCase(id: String): String =
        id.split('_').filter(String::isNotEmpty).joinToString(" ") { it.lowercase() }

    fun percent(fraction: Double): String = String.format(Locale.ROOT, "%.1f%%", fraction * 100)

    fun level(value: Double): String = String.format(Locale.ROOT, "%.2f", value).trimEnd('0').trimEnd('.')

    fun level(progress: LevelProgress): String = if (progress.maxed) progress.level.toString() else level(progress.fractional)
}
