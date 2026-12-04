package dev.gsm.features.general.itemlist

import com.mojang.blaze3d.platform.InputConstants
import com.mojang.blaze3d.platform.cursor.CursorTypes
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.overlay.OverlayButton
import dev.gsm.features.render.ContainerSearchState
import dev.gsm.features.render.SearchFocus
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.ContainerPanelBounds
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import org.slf4j.LoggerFactory
import java.util.concurrent.CompletableFuture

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
    private val setColumns: (Int) -> Unit,
    private val sort: () -> ItemSort,
    private val setSort: (ItemSort) -> Unit,
    private val reversed: () -> Boolean,
    private val setReversed: (Boolean) -> Unit,
    private val prices: (ItemSort) -> SortPrices,
    private val searchLore: () -> Boolean,
    private val favourites: () -> Set<String>,
    private val externalSearch: () -> ContainerSearchState? = { null },
) {
    private class Filtered(
        val catalog: ItemCatalog,
        val query: String,
        val sort: ItemSort,
        val reversed: Boolean,
        val priceVersion: Long,
        val searchLore: Boolean,
        val favourites: Set<String>,
        val onlyFavourites: Boolean,
        val entries: List<CatalogEntry>,
    )

    val search = ContainerSearchState(SearchFocus.containers) { listener, focused ->
        Minecraft.getInstance().onTextInputFocusChange(listener, focused)
    }
    private class CatalogBuild(val index: NeuRepoIndex, val catalog: CompletableFuture<ItemCatalog>)

    private var catalogBuild: CatalogBuild? = null
    private var filtered: Filtered? = null
    private var firstItem = 0
    private var onlyFavourites = false
    private val wheel = WheelSteps()
    private var warmed = 0
    private var layoutKey: LayoutKey? = null
    private data class LayoutKey(
        val width: Int, val height: Int, val right: Int, val columns: Int,
        val occupied: List<ContainerPanelBounds>, val showSearch: Boolean,
    )
    val bounds get() = layout?.bounds
    val matchCount: Int get() = filtered?.entries?.size ?: 0
    private var layout: PanelLayout? = null
    private var resizing = false
    private var resizeRight = 0
    private var visible: List<CatalogEntry> = emptyList()
    private var hoveredId: String? = null
    private var pageEntries: List<CatalogEntry>? = null
    private var pageSize = 0
    private var shownPage = ItemListLogic.page(0, 0, 0)
    private var pageLabel = "1/1"
    private var statusMessage = ""
    private var statusWidth = 0
    private var statusText = ""

    fun itemAt(mouseX: Int, mouseY: Int): String? =
        layout?.cellAt(mouseX, mouseY)?.let(visible::getOrNull)?.item?.id

    fun contains(mouseX: Int, mouseY: Int): Boolean {
        val current = layout ?: return false
        return current.contains(mouseX, mouseY) || current.edgeContains(mouseX, mouseY)
    }

    fun hide() {
        layoutKey = null
        layout = null
        wheel.clear()
        resizing = false
        pageEntries = null
        visible = emptyList()
        hoveredId = null
        if (search.active) search.setFocused(false)
    }

    fun render(
        graphics: GuiGraphicsExtractor, screenWidth: Int, screenHeight: Int, reservedRight: Int,
        mouseX: Int, mouseY: Int, recipeIndex: NeuRepoIndex? = null, occupied: List<ContainerPanelBounds> = emptyList(),
    ) {
        val client = Minecraft.getInstance()
        val external = externalSearch()
        val showSearch = external == null
        val activeSearch = external ?: search
        if (!showSearch && search.active) search.setFocused(false)
        val key = LayoutKey(screenWidth, screenHeight, reservedRight, maxColumns(), occupied, showSearch)
        if (key != layoutKey) {
            layout = ItemListLogic.panelLayout(screenWidth, screenHeight, reservedRight, key.columns, occupied, showSearch)
            layoutKey = key
        }
        val current = layout
        hoveredId = null
        if (current == null) {
            pageEntries = null
            visible = emptyList()
            search.setFocused(false)
            resizing = false
            return
        }
        val index = recipeIndex ?: NeuRepo.index
        val catalog = index?.let(::catalog)
        val buildFailed = catalogBuild?.catalog?.isCompletedExceptionally == true
        val font = client.font
        graphics.nextStratum()
        RoundedBoxes.outlined(graphics, current.x, current.y, current.x + current.width, current.y + current.height, PANEL_COLOR, UiTheme.outline)
        val gripHovered = resizing || current.edgeContains(mouseX, mouseY)
        graphics.roundedFill(current.x, current.y + GRIP_INSET, current.x + 2, current.y + current.height - GRIP_INSET, if (gripHovered) UiTheme.accent else UiTheme.edge, RoundedBoxes.CONTROL_RADIUS)
        if (gripHovered) graphics.requestCursor(CursorTypes.RESIZE_EW)
        if (index == null || catalog == null) {
            visible = emptyList()
            pageEntries = null
            drawStatus(graphics, current, if (buildFailed) "could not build item list" else "loading items")
            if (showSearch) drawSearch(graphics, current, 0)
            return
        }
        val entries = entries(catalog, activeSearch)
        if (pageEntries !== entries || pageSize != current.pageSize || shownPage.range.first != firstItem) {
            pageEntries = entries
            pageSize = current.pageSize
            shownPage = ItemListLogic.pageFromFirst(entries.size, pageSize, firstItem)
            firstItem = shownPage.range.first
            pageLabel = "${shownPage.index + 1}/${shownPage.count}"
            visible = entries.subList(shownPage.range.first, shownPage.range.last + 1)
        }
        drawPager(graphics, current, shownPage, mouseX, mouseY)
        val favourite = favourites()
        for ((cell, entry) in visible.withIndex()) {
            val x = current.cellX(cell)
            val y = current.cellY(cell)
            val hovered = mouseX in x until x + ItemListLogic.CELL && mouseY in y until y + ItemListLogic.CELL
            if (entry.item.id in favourite) graphics.fill(x, y, x + ItemListLogic.CELL, y + ItemListLogic.CELL, UiTheme.accent(0x40))
            if (hovered && !resizing) {
                graphics.fill(x, y, x + ItemListLogic.CELL, y + ItemListLogic.CELL, UiTheme.hover)
                hoveredId = entry.item.id
            }
        }
        for ((cell, entry) in visible.withIndex()) {
            if (cell % current.columns == 0) graphics.nextStratum()
            graphics.item(RepoItemStacks.stack(index, entry.item.id), current.cellX(cell) + 1, current.cellY(cell) + 1)
        }
        if (visible.isEmpty()) drawStatus(graphics, current, if (index.items.isEmpty()) "repo is empty" else "no matching items")
        if (showSearch) drawSearch(graphics, current, entries.size)
        hoveredId?.let { graphics.setComponentTooltipForNextFrame(font, RepoItemStacks.tooltip(index, it) + ItemList.actionHint(), mouseX, mouseY) }
    }

    fun click(mouseX: Int, mouseY: Int, button: OverlayButton, canFocusSearch: Boolean): PanelClick {
        val current = layout
        if (current != null && button == OverlayButton.LEFT && current.edgeContains(mouseX, mouseY)) {
            if (search.active) search.setFocused(false)
            resizeRight = current.x + current.width + ItemListLogic.MARGIN
            resizing = true
            return PanelClick.Handled
        }
        if (current == null || !current.bounds.contains(mouseX, mouseY)) {
            if (search.active) search.setFocused(false)
            return PanelClick.Ignored
        }
        if (current.searchContains(mouseX, mouseY)) {
            when (button) {
                OverlayButton.LEFT -> if (canFocusSearch && !search.active) search.setFocused(true)
                OverlayButton.RIGHT -> {
                    search.clear()
                    firstItem = 0
                }
            }
            return PanelClick.Handled
        }
        if (search.active) search.setFocused(false)
        PanelControl.entries.firstOrNull { current.controlBounds(it).contains(mouseX, mouseY) }?.let {
            if (it == PanelControl.SORT && button == OverlayButton.RIGHT) setReversed(!reversed())
            if (button == OverlayButton.LEFT) when (it) {
                PanelControl.PREVIOUS -> turnPage(-1)
                PanelControl.NEXT -> turnPage(1)
                PanelControl.SORT -> setSort(ItemSort.entries[(sort().ordinal + 1) % ItemSort.entries.size])
                PanelControl.FAV -> onlyFavourites = !onlyFavourites
            }
            return PanelClick.Handled
        }
        val id = itemAt(mouseX, mouseY) ?: return PanelClick.Handled
        return PanelClick.Open(RecipeQuery(id, RecipeMode.clickedWith(button)))
    }

    fun scroll(mouseX: Int, mouseY: Int, amount: Double): Boolean {
        if (!contains(mouseX, mouseY) || amount == 0.0) return false
        turnPage(-wheel.take(amount))
        return true
    }

    fun type(text: String) {
        search.appendText(text)
        firstItem = 0
    }

    fun drag(mouseX: Int): Boolean {
        if (!resizing) return false
        val right = layoutKey?.right ?: return false
        val columns = ItemListLogic.draggedColumns(resizeRight, right, mouseX)
        if (columns != maxColumns()) setColumns(columns)
        return true
    }

    fun release(): Boolean {
        val captured = resizing
        resizing = false
        return captured
    }

    private fun turnPage(step: Int) {
        if (step == 0 || pageSize == 0) return
        val current = firstItem / pageSize
        if (step > 0 && current + 1 >= shownPage.count) return
        val previousPartial = step < 0 && firstItem % pageSize != 0
        val next = current.toLong() + step + if (previousPartial) 1 else 0
        firstItem = next.coerceIn(0, (shownPage.count - 1).toLong()).toInt() * pageSize
    }

    fun prepare(index: NeuRepoIndex) {
        val current = catalog(index) ?: return
        val window = Minecraft.getInstance().window
        val slots = minOf(maxColumns(), window.guiScaledWidth / ItemListLogic.CELL) * (window.guiScaledHeight / ItemListLogic.CELL)
        val end = minOf(current.entries.size, slots, warmed + 8)
        while (warmed < end) RepoItemStacks.stack(index, current.entries[warmed++].item.id)
    }

    private fun catalog(index: NeuRepoIndex): ItemCatalog? {
        val build = catalogBuild?.takeIf { it.index === index } ?: CatalogBuild(index, buildCatalog(index)).also {
            catalogBuild = it
            warmed = 0
        }
        return if (build.catalog.isDone && !build.catalog.isCompletedExceptionally) build.catalog.join() else null
    }

    private fun buildCatalog(index: NeuRepoIndex): CompletableFuture<ItemCatalog> =
        CompletableFuture.supplyAsync { ItemCatalog(index) }.whenComplete { _, error ->
            if (error != null) logger.error("Could not build the item list catalog", error)
        }

    private fun entries(currentCatalog: ItemCatalog, activeSearch: ContainerSearchState): List<CatalogEntry> {
        val query = activeSearch.query
        val currentSort = sort()
        val reverse = reversed()
        val sortPrices = prices(currentSort)
        val lore = searchLore()
        val favourite = favourites()
        filtered?.takeIf {
            it.catalog === currentCatalog && it.query == query && it.sort == currentSort && it.reversed == reverse &&
                it.priceVersion == sortPrices.version && it.searchLore == lore && it.favourites === favourite && it.onlyFavourites == onlyFavourites
        }?.let { return it.entries }
        if (filtered?.query != query || filtered?.sort != currentSort || filtered?.reversed != reverse || filtered?.onlyFavourites != onlyFavourites) firstItem = 0
        val entries = currentCatalog.matching(activeSearch, currentSort, lore, favourite, onlyFavourites, reverse, sortPrices)
        filtered = Filtered(currentCatalog, query, currentSort, reverse, sortPrices.version, lore, favourite, onlyFavourites, entries)
        return entries
    }

    private fun drawPager(graphics: GuiGraphicsExtractor, layout: PanelLayout, page: ItemPage, mouseX: Int, mouseY: Int) {
        val font = Minecraft.getInstance().font
        for (control in PanelControl.entries) {
            val bounds = layout.controlBounds(control)
            val available = when (control) {
                PanelControl.PREVIOUS -> firstItem > 0
                PanelControl.NEXT -> page.index + 1 < page.count
                else -> true
            }
            val hovered = bounds.contains(mouseX, mouseY)
            val label = when (control) {
                PanelControl.PREVIOUS -> "<"
                PanelControl.NEXT -> ">"
                PanelControl.SORT -> if (bounds.width >= font.width("sort") + 2) "sort" else "s"
                PanelControl.FAV -> if (bounds.width >= font.width("fav") + 2) "fav" else "f"
            }
            val selected = control == PanelControl.FAV && onlyFavourites
            graphics.roundedFill(bounds.x, bounds.y, bounds.x + bounds.width, bounds.y + bounds.height,
                if (selected) UiTheme.selected else if (available && hovered) UiTheme.hover else UiTheme.raised, RoundedBoxes.CONTROL_RADIUS)
            graphics.text(font, label, bounds.x + (bounds.width - font.width(label)) / 2, bounds.y + 2,
                if (available) UiTheme.text else UiTheme.muted, false)
            if (hovered) {
                val hint = when (control) {
                    PanelControl.SORT -> listOf("sort: ${sort().label}, ${sort().orderLabel(reversed())}", "right click to reverse")
                    PanelControl.FAV -> listOf("favourites only: ${if (onlyFavourites) "on" else "off"}")
                    else -> listOf("page $pageLabel")
                }
                graphics.setComponentTooltipForNextFrame(font, hint.map(Component::literal), mouseX, mouseY)
            }
        }
        val available = layout.width - 2 * (ItemListLogic.PADDING + layout.pagerWidth + if (layout.compact) 0 else layout.controlWidth + 1)
        if (font.width(pageLabel) <= available) {
            graphics.text(font, pageLabel, layout.x + (layout.width - font.width(pageLabel)) / 2, layout.pagerY + 2, UiTheme.secondary, false)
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
        RoundedBoxes.outlined(graphics, left, top, right, top + ItemListLogic.SEARCH_HEIGHT, UiTheme.input,
            if (search.active) UiTheme.accent else UiTheme.edge, RoundedBoxes.CONTROL_RADIUS)
        val prompt = search.query.isEmpty()
        val count = if (layout.columns > 2) matches.toString() else ""
        val textWidth = (right - left - 6 - if (count.isEmpty()) 0 else font.width(count) + 4).coerceAtLeast(0)
        val query = search.query
        val beforeCaret = query.substring(0, search.caret)
        val start = if (search.active) search.caret - font.plainSubstrByWidth(beforeCaret, (textWidth - 1).coerceAtLeast(0), true).length else 0
        val text = font.plainSubstrByWidth(if (prompt) "search items" else query.substring(start), textWidth)
        val textY = top + (ItemListLogic.SEARCH_HEIGHT - font.lineHeight) / 2 + 1
        fun position(index: Int) = left + 3 + font.width(text.substring(0, (index - start).coerceIn(0, text.length)))
        if (search.active && search.selectionStart != search.selectionEnd) {
            graphics.fill(position(search.selectionStart), textY - 1, position(search.selectionEnd), textY + font.lineHeight, UiTheme.selected)
        }
        graphics.text(font, text, left + 3, textY, if (prompt) UiTheme.muted else UiTheme.text, false)
        graphics.text(font, count, right - 3 - font.width(count), textY, UiTheme.muted, false)
        if (search.active) {
            val caret = position(search.caret)
            graphics.fill(caret, textY - 1, caret + 1, textY + font.lineHeight, UiTheme.accent)
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(ItemListPanel::class.java)
        val PANEL_COLOR = UiTheme.panel and 0x00FFFFFF or (0xD8 shl 24)
        const val GRIP_INSET = RoundedBoxes.PANEL_RADIUS.toInt()
    }
}
