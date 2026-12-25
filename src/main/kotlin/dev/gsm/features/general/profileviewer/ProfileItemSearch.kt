package dev.gsm.features.general.profileviewer

import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.inventory.ContainerSearchState
import dev.gsm.features.inventory.ItemLoreIndex
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.stripFormatting
import net.minecraft.world.item.ItemStack

internal data class ItemLocation(val kind: InventoryKind, val page: Int, val slot: Int)

internal class FoundItem(val at: ItemLocation, val stack: ItemStack, val name: String, val rarity: String?, val place: String)

internal class ProfileItemSearch {
    private class Entry(val item: FoundItem, val lore: ItemLoreIndex)

    private var view: ProfileView? = null
    private var entries = emptyList<Entry>()
    private var query = ""
    private var found = emptyList<FoundItem>()

    fun find(view: ProfileView, text: String): List<FoundItem>? {
        val wanted = text.trim()
        if (wanted.isEmpty()) return null
        val sameView = view === this.view
        if (sameView && wanted == query) return found
        if (!sameView) {
            entries = index(view.inventories)
            this.view = view
        }
        query = wanted
        val search = ContainerSearchState().apply { appendText(wanted) }
        found = entries
            .filter { search.matchesPrepared(it.item.name, it.lore, it.item.rarity, searchLore = true) }
            .map(Entry::item)
            .sortedByDescending { it.name.contains(wanted, ignoreCase = true) }
        return found
    }

    private fun index(inventories: Map<InventoryKind, InventoryView>): List<Entry> = buildList {
        for ((kind, inventory) in inventories) {
            val pages = (inventory as? InventoryView.Pages)?.pages ?: continue
            pages.forEachIndexed { page, stacks ->
                val place = inventory.names.getOrNull(page) ?: if (pages.size > 1) "${kind.label}, page ${page + 1}" else kind.label
                stacks.forEachIndexed { slot, stack ->
                    if (!stack.isEmpty) add(entry(ItemLocation(kind, page, slot), stack, place))
                }
            }
        }
    }

    private fun entry(at: ItemLocation, stack: ItemStack, place: String): Entry {
        val meta = SkyBlockItemUtil.metadata(stack)
        val name = stripFormatting(meta.displayName.ifBlank { stack.hoverName.string })
        val lore = ItemLoreIndex.fromStripped(meta.lore.map(::stripFormatting), displayName = name)
        return Entry(FoundItem(at, stack, name, meta.rarity, place), lore)
    }
}

internal object ProfileSearchResults {
    private const val ROW_HEIGHT = 42f
    private const val GAP = 6f
    private const val TWO_COLUMN_WIDTH = 480f

    fun draw(ctx: ProfilePageContext, top: Float, found: List<FoundItem>): Float {
        val draw = ctx.draw
        val x = ctx.content.x
        val w = ctx.content.w
        if (found.isEmpty()) {
            return ProfilePages.drawEmptyState(draw, UiRect(x, top - 8f, w, 0f), "No Items Found", "nothing in these containers matches")
        }
        ProfileDraw.sectionHeader(draw, x, x + w, top + 6f, "Found Items", found.size.toString())
        val rowsTop = top + 24f
        val columns = if (w >= TWO_COLUMN_WIDTH) 2 else 1
        val rowW = (w - (columns - 1) * GAP) / columns
        found.forEachIndexed { index, item ->
            val row = UiRect(x + index % columns * (rowW + GAP), rowsTop + index / columns * (ROW_HEIGHT + GAP), rowW, ROW_HEIGHT)
            if (row.intersects(ctx.clip)) drawRow(ctx, row, item)
        }
        return rowsTop - top + Math.ceilDiv(found.size, columns) * (ROW_HEIGHT + GAP)
    }

    private fun drawRow(ctx: ProfilePageContext, row: UiRect, item: FoundItem) {
        val draw = ctx.draw
        val hovered = draw.hovered(row) && ctx.clip.contains(draw.mouseX, draw.mouseY)
        draw.outlined(row, if (hovered) UiTheme.hover else UiTheme.raised, if (hovered) UiTheme.edge else UiTheme.divider, UiTheme.cardRadius)
        val slot = UiRect(row.x + 7f, row.cy - 14f, 28f, 28f)
        ProfileDraw.itemSlot(draw, ctx.overlay, slot, item.stack, ctx.clip)
        val textX = slot.right + 10f
        val textW = (row.right - textX - 26f).coerceAtLeast(0f)
        draw.text(ProfileDraw.cleanDisplayName(item.name), textX, row.cy - 7f, ProfileColors.rarityOrDefault(item.rarity), 12f, maxWidth = textW, strong = true)
        draw.text(item.place, textX, row.cy + 8f, UiTheme.muted, 11f, maxWidth = textW)
        if (hovered) {
            draw.icon(UiIcon.ARROW_RIGHT, row.right - 14f, row.cy, UiTheme.secondary, 10f)
            ctx.overlay.hoveredItem = item.stack
        }
        ctx.registerHit(row) { ctx.onFindItem(item.at) }
    }
}
