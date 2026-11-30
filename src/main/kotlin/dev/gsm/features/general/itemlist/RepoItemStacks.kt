package dev.gsm.features.general.itemlist

import com.google.common.collect.ImmutableMultimap
import com.mojang.authlib.GameProfile
import com.mojang.authlib.properties.Property
import com.mojang.authlib.properties.PropertyMap
import dev.gsm.GsmMod
import dev.gsm.core.repo.NeuIngredient
import dev.gsm.core.repo.NeuItem
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.util.formatCoins
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ResolvableProfile
import java.util.UUID

internal object RepoItemStacks {
    private const val TEXTURES = "textures"
    private var cachedIndex: NeuRepoIndex? = null
    private val stacks = HashMap<String, ItemStack>()

    fun stack(index: NeuRepoIndex, id: String): ItemStack {
        if (cachedIndex !== index) {
            cachedIndex = index
            stacks.clear()
        }
        return stacks.getOrPut(id) {
            when {
                id == NeuIngredient.COINS -> ItemStack(Items.GOLD_NUGGET)
                else -> index.item(id)?.let(::build) ?: ItemStack(Items.BARRIER)
            }
        }
    }

    fun displayName(index: NeuRepoIndex, id: String): String = when (id) {
        NeuIngredient.COINS -> "coins"
        else -> index.item(id)?.plainName?.let(ItemListLogic::cleanName)?.ifEmpty { null } ?: id
    }

    fun tooltip(index: NeuRepoIndex, id: String, count: Double = 1.0, note: String? = null): List<Component> = buildList {
        val item = index.item(id)
        when {
            id == NeuIngredient.COINS -> add(Component.literal("coins").withStyle(ChatFormatting.GOLD))
            item == null -> add(Component.literal(id).withStyle(ChatFormatting.RED))
            else -> {
                add(Component.literal(ItemListLogic.cleanName(item.displayName).ifEmpty { item.id }))
                item.lore.forEach { add(Component.literal(it)) }
            }
        }
        RecipeLayouts.countLabel(count)?.let { add(label("amount", it, ChatFormatting.WHITE)) }
        note?.let { add(Component.literal(it).withStyle(ChatFormatting.GRAY)) }
        if (id != NeuIngredient.COINS) {
            val npcSell = NeuRepo.npcSellPrices.value?.price(item?.id ?: id)
            ItemListLogic.priceLines(item?.id ?: id, count, GsmMod.prices.currentSnapshot(), npcSell).forEach {
                add(label(it.label, formatCoins(it.coins), ChatFormatting.GOLD))
            }
        }
        if (Minecraft.getInstance().options.advancedItemTooltips) add(Component.literal(id).withStyle(ChatFormatting.DARK_GRAY))
    }

    private fun label(label: String, value: String, color: ChatFormatting): Component =
        Component.literal("$label: ").withStyle(ChatFormatting.GRAY).append(Component.literal(value).withStyle(color))

    private fun build(item: NeuItem): ItemStack {
        val type = itemType(LegacyItemIds.modernPath(item.minecraftId, item.damage))
        val stack = ItemStack(type)
        val texture = item.skullTexture
        if (texture != null && type == Items.PLAYER_HEAD) stack.set(DataComponents.PROFILE, profile(texture))
        if (item.glint) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true)
        return stack
    }

    private fun itemType(path: String): Item {
        val key = Identifier.tryParse(path) ?: return Items.BARRIER
        val type = BuiltInRegistries.ITEM.getOptional(key).orElse(Items.BARRIER)
        return if (type == Items.AIR) Items.BARRIER else type
    }

    private fun profile(texture: String): ResolvableProfile {
        val properties = PropertyMap(ImmutableMultimap.of(TEXTURES, Property(TEXTURES, texture)))
        return ResolvableProfile.createResolved(GameProfile(UUID.nameUUIDFromBytes(texture.toByteArray()), "", properties))
    }
}
