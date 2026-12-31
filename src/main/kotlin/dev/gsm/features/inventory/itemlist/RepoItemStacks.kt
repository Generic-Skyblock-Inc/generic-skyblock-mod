package dev.gsm.features.inventory.itemlist

import com.google.common.collect.ImmutableMultimap
import com.mojang.authlib.GameProfile
import com.mojang.authlib.properties.Property
import com.mojang.authlib.properties.PropertyMap
import dev.gsm.GsmMod
import dev.gsm.core.data.PriceService
import dev.gsm.core.repo.NeuIngredient
import dev.gsm.core.repo.NeuItem
import dev.gsm.core.repo.NeuItemOverlay
import dev.gsm.core.repo.NeuPetNumbers
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.repo.NpcSellPrices
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.skyblock.SkyBlockItemData
import dev.gsm.features.general.navigation.NavigationLogic
import dev.gsm.features.render.TexturepackRemover
import dev.gsm.util.formatCoins
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.CompoundTag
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
    private var cachedVanilla: TexturepackRemover.Items? = null
    private val stacks = HashMap<String, ItemStack>()

    fun stack(index: NeuRepoIndex, id: String): ItemStack {
        val vanilla = TexturepackRemover.current()
        if (cachedIndex !== index || cachedVanilla !== vanilla) {
            cachedIndex = index
            cachedVanilla = vanilla
            stacks.clear()
        }
        return stacks.getOrPut(id) {
            when {
                id == NeuIngredient.COINS -> ItemStack(Items.GOLD_NUGGET)
                else -> index.item(id)?.let { build(it, index.itemOverlays[it.id], vanilla) } ?: ItemStack(Items.BARRIER)
            }
        }
    }

    fun displayName(index: NeuRepoIndex, id: String): String = when (id) {
        NeuIngredient.COINS -> "Coins"
        else -> index.item(id)?.let { ItemListLogic.displayName(it) } ?: id
    }

    private class Tooltip(
        val index: NeuRepoIndex, val id: String, val count: Double, val note: String?,
        val prices: PriceService.Snapshot, val sellPrices: NpcSellPrices?, val advanced: Boolean, val maxedPets: Boolean,
        val lines: List<Component>,
    )

    private var lastTooltip: Tooltip? = null

    fun tooltip(index: NeuRepoIndex, id: String, count: Double = 1.0, note: String? = null): List<Component> {
        val advanced = Minecraft.getInstance().options.advancedItemTooltips
        val maxedPets = Minecraft.getInstance().hasShiftDown()
        val prices = GsmMod.prices.currentSnapshot()
        val sellPrices = if (id == NeuIngredient.COINS) null else NeuRepo.npcSellPrices.value
        lastTooltip?.let {
            if (it.index === index && it.id == id && it.count == count && it.note == note && it.prices === prices &&
                it.sellPrices === sellPrices && it.advanced == advanced && it.maxedPets == maxedPets) return it.lines
        }
        val lines = buildList {
            val item = index.item(id)
            when {
                id == NeuIngredient.COINS -> add(Component.literal("Coins").withStyle(ChatFormatting.GOLD))
                item == null -> add(Component.literal(id).withStyle(ChatFormatting.RED))
                ItemListLogic.isPet(item) -> {
                    val pet = ItemListLogic.petPreview(item, ItemListLogic.petNumbers(index, item) ?: NeuPetNumbers(), maxedPets)
                    add(Component.literal(pet.name))
                    pet.lore.forEach { add(Component.literal(it)) }
                    pet.maxLevel?.let { add(Component.literal("Shift for lvl $it").withStyle(ChatFormatting.DARK_GRAY)) }
                }
                else -> {
                    val name = ItemListLogic.displayName(item)
                    val enchantLine = ItemListLogic.enchantLine(item)
                    val title = enchantLine
                        ?: if (name == item.plainName) item.displayName else item.displayName.takeWhileFormatting() + name
                    add(Component.literal(title))
                    item.lore.filterNot { it === enchantLine }.forEach { add(Component.literal(it)) }
                }
            }
            RecipeLayouts.countLabel(count)?.let { add(label("amount", it, ChatFormatting.WHITE)) }
            item?.location?.let { add(label("location", NavigationLogic.locationSummary(it), ChatFormatting.AQUA)) }
            note?.let { add(Component.literal(it).withStyle(ChatFormatting.GRAY)) }
            if (id != NeuIngredient.COINS) {
                val npcSell = sellPrices?.price(item?.id ?: id)
                ItemListLogic.priceLines(item?.id ?: id, count, prices, npcSell).forEach {
                    add(label(it.label, formatCoins(it.coins), ChatFormatting.GOLD))
                }
            }
            if (advanced) add(Component.literal(id).withStyle(ChatFormatting.DARK_GRAY))
        }
        lastTooltip = Tooltip(index, id, count, note, prices, sellPrices, advanced, maxedPets, lines)
        return lines
    }

    fun foldTooltip(cell: ListCell): List<Component> {
        val item = cell.entry.item
        val fold = cell.fold ?: return emptyList()
        val format = (ItemListLogic.enchantLine(item) ?: item.displayName.takeUnless { ItemListLogic.isPet(item) }.orEmpty()).takeWhileFormatting()
        return listOf(
            Component.literal(format + fold.name),
            Component.literal("${fold.size} ${if (ItemListLogic.isPet(item)) "rarities" else "tiers"}").withStyle(ChatFormatting.GRAY),
            Component.literal(if (fold.expanded) "Click to fold" else "Click to show all").withStyle(ChatFormatting.DARK_GRAY),
        )
    }

    private fun String.takeWhileFormatting(): String {
        var end = 0
        while (end + 1 < length && this[end] == '§') end += 2
        return substring(0, end)
    }

    private fun label(label: String, value: String, color: ChatFormatting): Component =
        Component.literal("$label: ").withStyle(ChatFormatting.GRAY).append(Component.literal(value).withStyle(color))

    private fun build(item: NeuItem, overlay: NeuItemOverlay?, vanilla: TexturepackRemover.Items?): ItemStack {
        val type = itemType(overlay?.minecraftId ?: LegacyItemIds.modernPath(item.minecraftId, item.damage))
        val stack = ItemStack(type)
        (overlay?.customData ?: plainItemData(item.id))?.let { SkyBlockItemData.write(stack, it) }
        val replacement = vanilla?.takeIf { overlay?.itemModel?.namespace == TexturepackRemover.HYPIXEL_NAMESPACE }?.let { TexturepackRemover.entry(it, item.id) }
        (replacement?.model ?: overlay?.itemModel)?.let { stack.set(DataComponents.ITEM_MODEL, it) }
        val texture = item.skullTexture
        when {
            replacement?.profile != null -> stack.set(DataComponents.PROFILE, replacement.profile)
            texture != null && type == Items.PLAYER_HEAD -> stack.set(DataComponents.PROFILE, profile(texture))
        }
        if (item.glint) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true)
        return stack
    }

    private fun plainItemData(id: String): CompoundTag? =
        if (';' in id) null else CompoundTag().apply { putString("id", id) }

    private fun itemType(path: String): Item {
        val key = Identifier.tryParse(path) ?: return Items.BARRIER
        val type = BuiltInRegistries.ITEM.getOptional(key).orElse(Items.BARRIER)
        return if (type == Items.AIR) Items.BARRIER else type
    }

    private fun profile(texture: String): ResolvableProfile {
        val normalized = SkullTextures.normalizeBase64(texture)
        val properties = PropertyMap(ImmutableMultimap.of(TEXTURES, Property(TEXTURES, normalized)))
        return ResolvableProfile.createResolved(GameProfile(UUID.nameUUIDFromBytes(normalized.toByteArray()), "", properties))
    }
}
