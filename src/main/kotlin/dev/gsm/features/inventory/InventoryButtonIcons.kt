package dev.gsm.features.inventory

import com.google.common.collect.ImmutableMultimap
import com.mojang.authlib.GameProfile
import com.mojang.authlib.properties.Property
import com.mojang.authlib.properties.PropertyMap
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.inventory.itemlist.ItemListLogic
import dev.gsm.features.inventory.itemlist.RepoItemStacks
import dev.gsm.ui.UiSearchFilter
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ResolvableProfile
import java.util.UUID

internal class IconChoice(val icon: String, val name: String) {
    val sortName = name.lowercase()
    private val searchable = "$sortName ${icon.replace('_', ' ')} $icon"

    fun matches(terms: List<String>): Boolean = terms.all { it in searchable }

    fun rank(query: String): Int = when {
        sortName == query -> 0
        sortName.startsWith(query) -> 1
        " $query" in sortName -> 2
        else -> 3
    }
}

internal object InventoryButtonIcons {
    private const val TEXTURES = "textures"
    private val textureHash = Regex("[0-9a-f]{40,64}")
    private val fixedStacks = HashMap<String, ItemStack>()
    private val unknown by lazy { ItemStack(Items.BARRIER) }
    private var choicesIndex: NeuRepoIndex? = null
    private var choices: List<IconChoice>? = null

    fun stack(icon: String): ItemStack {
        fixedStacks[icon]?.let { return it }
        (vanilla(icon) ?: skull(icon))?.let { stack ->
            fixedStacks[icon] = stack
            return stack
        }
        val id = icon.uppercase()
        val index = NeuRepo.index?.takeIf { id in it.items } ?: return unknown
        return RepoItemStacks.stack(index, id)
    }

    fun iconOf(stack: ItemStack): String {
        val marketId = SkyBlockItemUtil.metadata(stack).marketId
        val index = if (marketId == null) null else NeuRepo.index
        val repoId = if (marketId == null) null else index?.resolve(marketId)?.takeIf { it in index.items }
        return repoId?.lowercase() ?: SkullTextures.itemTextureHash(stack) ?: BuiltInRegistries.ITEM.getKey(stack.item).toShortString()
    }

    fun choices(): List<IconChoice> {
        val index = NeuRepo.index
        choices?.takeIf { choicesIndex === index }?.let { return it }
        val vanilla = BuiltInRegistries.ITEM.filter { it != Items.AIR }.associate { item ->
            BuiltInRegistries.ITEM.getKey(item).toShortString() to ItemStack(item).hoverName.string
        }
        val skyBlock = index?.items?.values.orEmpty().associate { it.id.lowercase() to ItemListLogic.displayName(it) }
        val built = (skyBlock + vanilla).map { (icon, name) -> IconChoice(icon, name) }.sortedBy(IconChoice::sortName)
        choicesIndex = index
        choices = built
        return built
    }

    fun search(choices: List<IconChoice>, query: String): List<IconChoice> {
        val terms = UiSearchFilter.terms(query)
        if (terms.isEmpty()) return choices
        val text = terms.joinToString(" ")
        return choices.filter { it.matches(terms) }.sortedBy { it.rank(text) }
    }

    private fun vanilla(icon: String): ItemStack? =
        Identifier.tryParse(icon)?.let { BuiltInRegistries.ITEM.getOptional(it).orElse(null) }?.takeUnless { it == Items.AIR }?.let(::ItemStack)

    private fun skull(icon: String): ItemStack? {
        if (!textureHash.matches(icon)) return null
        val properties = PropertyMap(ImmutableMultimap.of(TEXTURES, Property(TEXTURES, SkullTextures.canonicalTexture(icon))))
        return ItemStack(Items.PLAYER_HEAD).apply {
            set(DataComponents.PROFILE, ResolvableProfile.createResolved(GameProfile(UUID.nameUUIDFromBytes(icon.toByteArray()), "", properties)))
        }
    }
}
