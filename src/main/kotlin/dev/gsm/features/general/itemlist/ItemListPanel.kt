package dev.gsm.features.general.itemlist

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.overlay.OverlayButton
import dev.gsm.features.render.ContainerSearchState
import dev.gsm.features.render.SearchFocus
import dev.gsm.ui.skija.UiTheme
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.input.MouseButtonEvent

internal sealed interface PanelClick {
    data object Ignored : PanelClick
    data object Handled : PanelClick
    data class Open(val query: RecipeQuery) : PanelClick
}

internal fun MouseButtonEvent.overlayButton(): OverlayButton? = when (button()) {
    InputConstants.MOUSE_BUTTON_LEFT -> OverlayButton.LEFT
    InputConstants.MOUSE_BUTTON_RIGHT -> OverlayButton.RIGHT
    else -> null
}

internal class ItemListPanel(
    private val maxColumns: () -> Int,
    private val sort: () -> ItemSort,
    private val searchLore: () -> Boolean,
    private val favourites: () -> Set<String>,
) {
    private class Filtered(
        val catalog: ItemCatalog,
        val query: String,
        val sort: ItemSort,
        val searchLore: Boolean,
        val favourites: Set<String>,
        val entries: List<CatalogEntry>,
    )

    val search = ContainerSearchState(SearchFocus.containers) { listener, focused ->
        Minecraft.getInstance().onTextInputFocusChange(listener, focused)
    }
    private var catalog: ItemCatalog? = null
    private var filtered: Filtered? = null
    private var page = 0
    private var layout: PanelLayout? = null
    private var visible: List<CatalogEntry> = emptyList()
    private var hoveredId: String? = null
    private var pageEntries: List<CatalogEntry>? = null
    private var pageSize = 0
    private var shownPage = ItemListLogic.page(0, 0, 0)
    private var pageLabel = "1/1"
    private var searchLabel: SearchLabel? = null
    private var statusMessage = ""
    private var statusWidth = 0
    private var statusText = ""

    private class SearchLabel(
        val query: String, val active: Boolean, val matches: Int, val width: Int,
        val count: String, val countWidth: Int, val text: String,
    )

    fun itemAt(mouseX: Int, mouseY: Int): String? =
        layout?.cellAt(mouseX, mouseY)?.let(visible::getOrNull)?.item?.id

    fun contains(mouseX: Int, mouseY: Int): Boolean = layout?.contains(mouseX, mouseY) == true

    fun hide() {
        layout = null
        pageEntries = null
        visible = emptyList()
        hoveredId = null
        if (search.active) search.setFocused(false)
    }

    fun render(
        graphics: GuiGraphicsExtractor, screenWidth: Int, screenHeight: Int, reservedRight: Int,
        mouseX: Int, mouseY: Int, recipeIndex: NeuRepoIndex? = null,
    ) {
        val current = ItemListLogic.panelLayout(screenWidth, screenHeight, reservedRight, maxColumns())
        layout = current
        hoveredId = null
        if (current == null) {
            hide()
            return
        }
        val font = Minecraft.getInstance().font
        graphics.fill(current.x, current.y, current.x + current.width, current.y + current.height, PANEL_COLOR)
        graphics.outline(current.x, current.y, current.width, current.height, UiTheme.outline)
        val index = recipeIndex ?: NeuRepo.index
        if (index == null) {
            visible = emptyList()
            pageEntries = null
            drawStatus(graphics, current, "loading repo")
            drawSearch(graphics, current, 0)
            return
        }
        val entries = entries(index)
        if (pageEntries !== entries || pageSize != current.pageSize || shownPage.index != page) {
            pageEntries = entries
            pageSize = current.pageSize
            shownPage = ItemListLogic.page(entries.size, pageSize, page)
            page = shownPage.index
            pageLabel = "${page + 1}/${shownPage.count}"
            visible = entries.subList(shownPage.range.first, shownPage.range.last + 1)
        }
        drawPager(graphics, current, shownPage, mouseX, mouseY)
        val favourite = favourites()
        for ((cell, entry) in visible.withIndex()) {
            val x = current.cellX(cell)
            val y = current.cellY(cell)
            val hovered = mouseX in x until x + ItemListLogic.CELL && mouseY in y until y + ItemListLogic.CELL
            if (entry.item.id in favourite) graphics.fill(x, y, x + ItemListLogic.CELL, y + ItemListLogic.CELL, UiTheme.accent(0x40))
            if (hovered) {
                graphics.fill(x, y, x + ItemListLogic.CELL, y + ItemListLogic.CELL, UiTheme.hover)
                hoveredId = entry.item.id
            }
            graphics.item(RepoItemStacks.stack(index, entry.item.id), x + 1, y + 1)
        }
        if (visible.isEmpty()) drawStatus(graphics, current, if (index.items.isEmpty()) "repo is empty" else "no matching items")
        drawSearch(graphics, current, entries.size)
        hoveredId?.let { graphics.setComponentTooltipForNextFrame(font, RepoItemStacks.tooltip(index, it), mouseX, mouseY) }
    }

    fun click(mouseX: Int, mouseY: Int, button: OverlayButton, canFocusSearch: Boolean): PanelClick {
        val current = layout
        if (current == null || !current.contains(mouseX, mouseY)) {
            if (search.active) search.setFocused(false)
            return PanelClick.Ignored
        }
        if (current.searchContains(mouseX, mouseY)) {
            when (button) {
                OverlayButton.LEFT -> if (canFocusSearch && !search.active) search.setFocused(true)
                OverlayButton.RIGHT -> {
                    search.clear()
                    page = 0
                }
            }
            return PanelClick.Handled
        }
        if (search.active) search.setFocused(false)
        current.pagerButtonAt(mouseX, mouseY)?.let {
            turnPage(it.step)
            return PanelClick.Handled
        }
        val id = itemAt(mouseX, mouseY) ?: return PanelClick.Handled
        return PanelClick.Open(RecipeQuery(id, RecipeMode.clickedWith(button)))
    }

    fun scroll(mouseX: Int, mouseY: Int, amount: Double): Boolean {
        if (!contains(mouseX, mouseY) || amount == 0.0) return false
        turnPage(if (amount > 0) -1 else 1)
        return true
    }

    fun type(text: String) {
        search.appendText(text)
        page = 0
    }

    private fun turnPage(step: Int) {
        page = (page + step).coerceIn(0, shownPage.count - 1)
    }

    private fun entries(index: NeuRepoIndex): List<CatalogEntry> {
        val currentCatalog = catalog?.takeIf { it.index === index } ?: ItemCatalog(index).also { catalog = it }
        val query = search.query
        val currentSort = sort()
        val lore = searchLore()
        val favourite = favourites()
        filtered?.takeIf {
            it.catalog === currentCatalog && it.query == query && it.sort == currentSort && it.searchLore == lore && it.favourites == favourite
        }?.let { return it.entries }
        if (filtered?.query != query) page = 0
        val matching = if (query.isBlank()) currentCatalog.entries else currentCatalog.entries.filter {
            search.matchesPrepared(it.item.plainName, if (lore) it.searchLore else emptyList(), it.rarity)
        }
        val entries = ItemListLogic.sorted(matching, currentSort, favourite)
        filtered = Filtered(currentCatalog, query, currentSort, lore, favourite, entries)
        return entries
    }

    private fun drawPager(graphics: GuiGraphicsExtractor, layout: PanelLayout, page: ItemPage, mouseX: Int, mouseY: Int) {
        val font = Minecraft.getInstance().font
        val hovered = layout.pagerButtonAt(mouseX, mouseY)
        for (button in PagerButton.entries) {
            val available = page.index + button.step in 0 until page.count
            val left = if (button == PagerButton.PREVIOUS) layout.x + ItemListLogic.PADDING
            else layout.x + layout.width - ItemListLogic.PADDING - ItemListLogic.PAGER_BUTTON
            graphics.fill(left, layout.pagerY, left + ItemListLogic.PAGER_BUTTON, layout.pagerY + ItemListLogic.PAGER_HEIGHT,
                if (available && button == hovered) UiTheme.hover else UiTheme.raised)
            val glyph = if (button == PagerButton.PREVIOUS) "<" else ">"
            graphics.text(font, glyph, left + (ItemListLogic.PAGER_BUTTON - font.width(glyph)) / 2, layout.pagerY + 2,
                if (!available) UiTheme.muted else if (button == hovered) UiTheme.text else UiTheme.secondary, false)
        }
        val label = pageLabel
        val available = layout.width - 2 * (ItemListLogic.PADDING + ItemListLogic.PAGER_BUTTON)
        if (font.width(label) <= available) {
            graphics.text(font, label, layout.x + (layout.width - font.width(label)) / 2, layout.pagerY + 2, UiTheme.secondary, false)
        }
    }

    private fun drawStatus(graphics: GuiGraphicsExtractor, layout: PanelLayout, message: String) {
        val font = Minecraft.getInstance().font
        if (statusMessage != message || statusWidth != layout.width) {
            statusMessage = message
            statusWidth = layout.width
            statusText = font.plainSubstrByWidth(message, statusWidth - 2 * ItemListLogic.PADDING)
        }
        graphics.text(font, statusText, layout.x + ItemListLogic.PADDING, layout.gridY, UiTheme.muted, false)
    }

    private fun drawSearch(graphics: GuiGraphicsExtractor, layout: PanelLayout, matches: Int) {
        val font = Minecraft.getInstance().font
        val left = layout.x + ItemListLogic.PADDING
        val right = layout.x + layout.width - ItemListLogic.PADDING
        val top = layout.searchY
        graphics.fill(left, top, right, top + ItemListLogic.SEARCH_HEIGHT, UiTheme.input)
        graphics.outline(left, top, right - left, ItemListLogic.SEARCH_HEIGHT, if (search.active) UiTheme.accent else UiTheme.edge)
        val prompt = search.query.isEmpty()
        val label = searchLabel?.takeIf {
            it.query == search.query && it.active == search.active && it.matches == matches && it.width == layout.width
        } ?: run {
            val count = matches.toString()
            val countWidth = font.width(count)
            val textWidth = (right - left - countWidth - 10).coerceAtLeast(0)
            val text = font.plainSubstrByWidth(if (prompt) "search items" else search.query, textWidth, search.active && !prompt)
            SearchLabel(search.query, search.active, matches, layout.width, count, countWidth, text).also { searchLabel = it }
        }
        val textY = top + (ItemListLogic.SEARCH_HEIGHT - font.lineHeight) / 2 + 1
        graphics.text(font, label.text, left + 3, textY, if (prompt) UiTheme.muted else UiTheme.text, false)
        graphics.text(font, label.count, right - 3 - label.countWidth, textY, UiTheme.muted, false)
        if (search.active) {
            val caret = left + 3 + if (prompt) 0 else font.width(label.text) + 1
            graphics.fill(caret, textY - 1, caret + 1, textY + font.lineHeight, UiTheme.accent)
        }
    }

    private companion object {
        val PANEL_COLOR = UiTheme.panel and 0x00FFFFFF or (0xD8 shl 24)
    }
}
