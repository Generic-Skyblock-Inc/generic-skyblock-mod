package dev.gsm.features.dungeons.tracker

import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.general.profileviewer.ProfileColors
import dev.gsm.features.inventory.itemlist.ItemListLogic
import dev.gsm.features.inventory.itemlist.RepoItemStacks
import dev.gsm.features.render.TexturepackRemover
import dev.gsm.ui.skija.UiTheme
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.item.MissingItemModel
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

internal class LootLooks(private val repository: () -> NeuRepoIndex? = NeuRepo::index) {
    private class VanillaIcon(val look: TexturepackRemover.Entry?, val stack: ItemStack)

    private val vanillaIcons = HashMap<String, VanillaIcon>()
    val coins by lazy { ItemStack(Items.GOLD_INGOT) }
    private var colorsFrom: NeuRepoIndex? = null
    private val colors = HashMap<String, Int?>()

    fun icon(id: String?): ItemStack? {
        val index = repository() ?: return null
        val item = id?.let(index::item) ?: return null
        val stack = RepoItemStacks.stack(index, item.id)
        return if (modelLoaded(stack)) stack else vanillaIcon(item.id, stack)
    }

    private fun vanillaIcon(id: String, stack: ItemStack): ItemStack? {
        val look = TexturepackRemover.vanillaLook(id)
        vanillaIcons[id]?.takeIf { it.look === look }?.let { return it.stack }
        val shown = look ?: TexturepackRemover.fallbackEntry(id) ?: return null
        val icon = stack.copy()
        icon.set(DataComponents.ITEM_MODEL, shown.model)
        shown.profile?.let { icon.set(DataComponents.PROFILE, it) }
        vanillaIcons[id] = VanillaIcon(look, icon)
        return icon
    }

    private fun modelLoaded(stack: ItemStack): Boolean {
        val model = stack.get(DataComponents.ITEM_MODEL) ?: return true
        return Minecraft.getInstance().modelManager.getItemModel(model) !is MissingItemModel
    }

    fun color(id: String?): Int = colorOrNull(id) ?: UNKNOWN_COLOR

    fun colorOrNull(id: String?): Int? {
        val index = repository()
        if (index !== colorsFrom) {
            colorsFrom = index
            colors.clear()
        }
        if (index == null || id == null) return null
        if (id !in colors) colors[id] = index.item(id)?.let { ProfileColors.rarity(ItemListLogic.rarityOf(it.lore)) }
        return colors[id]
    }

    private companion object {
        val UNKNOWN_COLOR = UiTheme.secondary
    }
}
