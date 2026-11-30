package dev.gsm.features.general.itemlist

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.repo.NeuIngredient
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.general.crafthelper.CraftHelper
import dev.gsm.features.general.crafthelper.CraftSummary
import dev.gsm.features.general.crafthelper.CraftTreeRows
import dev.gsm.features.general.crafthelper.TrackedCraft
import dev.gsm.features.general.crafthelper.TreeRow
import dev.gsm.features.overlay.OverlayButton
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatCoins
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import kotlin.math.roundToInt

internal class RecipeScreen(
    private val index: NeuRepoIndex,
    initial: RecipeQuery,
    private val parent: Screen?,
) : Screen(Component.literal("recipes")) {
    private class PlacedView(val view: RecipeView, val x: Int, val y: Int)

    private class Tab(val kind: RecipeKind, val x: Int, val y: Int, val width: Int)

    private enum class HeaderButton { BACK, PREVIOUS, NEXT, TREE }

    private enum class TreeControl { TRACK, LESS, MORE }

    private val history = RecipeHistory(initial)
    private var kinds: List<RecipeKind> = emptyList()
    private var views: List<RecipeView> = emptyList()
    private var pages: List<IntRange> = emptyList()
    private var tabs: List<Tab> = emptyList()
    private var panelX = 0
    private var panelY = 0
    private var panelWidth = 0
    private var panelHeight = 0
    private var bodyTop = 0
    private var placed: List<PlacedView> = emptyList()
    private var hovered: RecipeSlot? = null
    private var treeMode = false
    private var treeItem: String? = null
    private var treeAmount = 1L
    private var tree: CraftSummary? = null
    private var treeRows: List<TreeRow> = emptyList()
    private val expanded = HashSet<String>()
    private var treeScroll = 0
    private var hoveredTreeRow: TreeRow? = null

    override fun init() {
        panelWidth = RecipeLayouts.WIDTH + 2 * PADDING
        panelX = ((width - panelWidth) / 2).coerceAtLeast(MARGIN)
        panelY = MARGIN
        panelHeight = height - 2 * MARGIN
        refresh()
    }

    override fun isPauseScreen(): Boolean = false

    override fun onClose() {
        minecraft.gui.setScreen(parent)
    }

    override fun removed() {
        ItemList.panel.hide()
        super.removed()
    }

    private fun refresh() {
        val entry = history.current
        val recipes = RecipeLookup.find(index, entry.query)
        kinds = RecipeLookup.kinds(recipes)
        val kind = entry.kind?.takeIf { it in kinds } ?: kinds.firstOrNull()
        entry.kind = kind
        views = RecipeLookup.ofKind(recipes, kind).map { recipe -> RecipeLayouts.layout(recipe) { RepoItemStacks.displayName(index, it) } }
        val tabsTop = panelY + PADDING + HEADER_HEIGHT + 2
        refreshTree()
        tabs = if (kinds.size > 1 && !treeMode) {
            val widths = kinds.map { font.width(it.label) + 8 }
            RecipeLayouts.flow(widths, RecipeLayouts.WIDTH, 2).mapIndexed { i, position ->
                Tab(kinds[i], panelX + PADDING + position.x, tabsTop + position.row * TAB_ROW, widths[i])
            }
        } else emptyList()
        val tabRows = tabs.maxOfOrNull { (it.y - tabsTop) / TAB_ROW + 1 } ?: 0
        bodyTop = tabsTop + tabRows * TAB_ROW + 2
        pages = RecipeLayouts.pages(views.map { it.height }, panelY + panelHeight - PADDING - bodyTop, GAP)
        entry.page = entry.page.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        placed = placeCurrentPage()
    }

    private fun canTree(): Boolean {
        val query = history.current.query
        return query.mode == RecipeMode.RECIPES && CraftHelper.enabled && CraftHelper.canTrack(index, query.itemId)
    }

    private fun refreshTree() {
        val itemId = history.current.query.itemId
        if (!canTree()) treeMode = false
        if (!treeMode) {
            treeItem = null
            tree = null
            treeRows = emptyList()
            return
        }
        if (treeItem != itemId) {
            treeItem = itemId
            treeAmount = CraftHelper.tracked?.takeIf { it.itemId == itemId }?.amount ?: 1L
            expanded.clear()
            expanded += CraftTreeRows.ROOT
            treeScroll = 0
        }
        val summary = CraftHelper.summarize(index, itemId, treeAmount)
        tree = summary
        treeRows = CraftTreeRows.flatten(summary.root, expanded)
        treeScroll = treeScroll.coerceIn(0, maxTreeScroll())
    }

    private fun toggleTreeMode() {
        treeMode = !treeMode
        refresh()
    }

    private fun toggleExpanded(row: TreeRow) {
        if (!expanded.remove(row.key)) expanded += row.key
        val summary = tree ?: return
        treeRows = CraftTreeRows.flatten(summary.root, expanded)
        treeScroll = treeScroll.coerceIn(0, maxTreeScroll())
    }

    private fun trackedHere(): Boolean = CraftHelper.tracked?.itemId == treeItem

    private fun toggleTracked() {
        val itemId = treeItem ?: return
        if (trackedHere()) CraftHelper.untrack() else CraftHelper.track(itemId, treeAmount)
    }

    private fun changeAmount(direction: Int) {
        val step = if (minecraft.hasShiftDown()) AMOUNT_SHIFT_STEP else 1L
        val next = (treeAmount + direction * step).coerceIn(1L, TrackedCraft.MAX_AMOUNT)
        if (next == treeAmount) return
        val wasTracked = trackedHere()
        treeAmount = next
        treeItem?.takeIf { wasTracked }?.let { CraftHelper.track(it, next) }
        refreshTree()
    }

    private fun placeCurrentPage(): List<PlacedView> {
        val range = pages.getOrNull(history.current.page) ?: return emptyList()
        var y = bodyTop
        return range.map { i -> PlacedView(views[i], panelX + PADDING, y).also { y += views[i].height + GAP } }
    }

    private fun navigate(query: RecipeQuery) {
        if (query == history.current.query) return
        if (RecipeLookup.find(index, query).isEmpty()) {
            ClientFeedback.sendActionbar("no ${query.mode.label} for ${RepoItemStacks.displayName(index, query.itemId)}")
            return
        }
        history.open(query)
        refresh()
    }

    private fun back() {
        if (history.back()) refresh()
    }

    private fun turnPage(step: Int) {
        if (treeMode) return
        val entry = history.current
        val next = (entry.page + step).coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        if (next == entry.page) return
        entry.page = next
        placed = placeCurrentPage()
    }

    private fun selectKind(kind: RecipeKind) {
        val entry = history.current
        if (entry.kind == kind) return
        entry.kind = kind
        entry.page = 0
        refresh()
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, a)
        graphics.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, UiTheme.panel)
        graphics.outline(panelX, panelY, panelWidth, panelHeight, UiTheme.outline)
        drawHeader(graphics, mouseX, mouseY)
        hovered = null
        hoveredTreeRow = null
        if (treeMode) {
            drawTree(graphics, mouseX, mouseY)
            hoveredTreeRow?.let { row ->
                graphics.setComponentTooltipForNextFrame(
                    font, RepoItemStacks.tooltip(index, row.node.itemId, row.node.needed.toDouble()), mouseX, mouseY,
                )
            }
            renderItemList(graphics, mouseX, mouseY)
            return
        }
        for (tab in tabs) {
            val selected = tab.kind == history.current.kind
            val hover = tabContains(tab, mouseX, mouseY)
            graphics.fill(tab.x, tab.y, tab.x + tab.width, tab.y + TAB_ROW - 2,
                when {
                    selected -> UiTheme.selected
                    hover -> UiTheme.hover
                    else -> UiTheme.raised
                })
            if (selected) graphics.fill(tab.x, tab.y + TAB_ROW - 3, tab.x + tab.width, tab.y + TAB_ROW - 2, UiTheme.accent)
            graphics.text(font, tab.kind.label, tab.x + 4, tab.y + 2, if (selected || hover) UiTheme.text else UiTheme.secondary, false)
        }
        var tooltip: RecipeSlot? = null
        for (view in placed) {
            drawView(graphics, view)
            val slot = view.view.slotAt(mouseX - view.x, mouseY - view.y)
            if (slot?.ingredient != null) {
                hovered = slot
                tooltip = slot
            }
        }
        if (placed.isEmpty()) graphics.text(font, "nothing found", panelX + PADDING, bodyTop, UiTheme.muted, false)
        tooltip?.ingredient?.let { ingredient ->
            graphics.setComponentTooltipForNextFrame(
                font, RepoItemStacks.tooltip(index, ingredient.id, ingredient.count, tooltip.note), mouseX, mouseY,
            )
        }
        renderItemList(graphics, mouseX, mouseY)
    }

    private fun renderItemList(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        if (ItemList.showsList) ItemList.panel.render(graphics, width, height, panelX + panelWidth, mouseX, mouseY)
        else ItemList.panel.hide()
    }

    private fun drawTree(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val top = bodyTop
        val hoveredControl = treeControlAt(mouseX, mouseY)
        for (control in TreeControl.entries) {
            val left = treeControlX(control)
            graphics.fill(left, top, left + treeControlWidth(control), top + HEADER_HEIGHT,
                if (control == hoveredControl) UiTheme.hover else UiTheme.raised)
            graphics.text(font, treeControlLabel(control), left + 4, top + 3,
                if (control == hoveredControl) UiTheme.text else UiTheme.secondary, false)
        }
        graphics.text(font, amountLabel(), treeControlX(TreeControl.TRACK) + treeControlWidth(TreeControl.TRACK) + 4, top + 3, UiTheme.text, false)
        tree?.let { summary ->
            val suffix = if (summary.unpriced > 0) " +${summary.unpriced}?" else ""
            val cost = "cost ${formatCoins(summary.total)}$suffix"
            graphics.text(font, cost, panelX + panelWidth - PADDING - font.width(cost), top + 3, UiTheme.secondary, false)
        }
        val rowsTop = treeRowsTop()
        val visible = treeRows.drop(treeScroll).take(visibleTreeRows())
        for ((offset, row) in visible.withIndex()) {
            val y = rowsTop + offset * TREE_ROW
            val rowLeft = panelX + PADDING
            val rowRight = panelX + panelWidth - PADDING
            val hover = mouseX in rowLeft until rowRight && mouseY in y until y + TREE_ROW
            if (hover) {
                hoveredTreeRow = row
                graphics.fill(rowLeft, y, rowRight, y + TREE_ROW, UiTheme.hover)
            }
            val x = rowLeft + row.depth * TREE_INDENT
            if (row.expandable) {
                graphics.text(font, if (row.key in expanded) "-" else "+", x + 1, y + 5, UiTheme.secondary, false)
            }
            graphics.item(RepoItemStacks.stack(index, row.node.itemId), x + 8, y + 1)
            val count = "${row.node.owned.coerceAtMost(row.node.needed)}/${row.node.needed}"
            val countX = rowRight - 2 - font.width(count)
            graphics.text(font, count, countX, y + 5, treeCountColor(row), false)
            val nameX = x + 27
            val name = RepoItemStacks.displayName(index, row.node.itemId)
            graphics.text(font, font.plainSubstrByWidth(name, (countX - 4 - nameX).coerceAtLeast(0)), nameX, y + 5, UiTheme.text, false)
        }
    }

    private fun treeCountColor(row: TreeRow): Int = when {
        row.node.have -> HudText.GREEN
        row.node.craftable -> HudText.YELLOW
        else -> UiTheme.error
    }

    private fun treeRowsTop(): Int = bodyTop + HEADER_HEIGHT + 4

    private fun visibleTreeRows(): Int = ((panelY + panelHeight - PADDING - treeRowsTop()) / TREE_ROW).coerceAtLeast(1)

    private fun maxTreeScroll(): Int = (treeRows.size - visibleTreeRows()).coerceAtLeast(0)

    private fun treeRowAt(mouseX: Int, mouseY: Int): TreeRow? {
        val rowsTop = treeRowsTop()
        if (mouseX !in panelX + PADDING until panelX + panelWidth - PADDING || mouseY < rowsTop) return null
        val offset = (mouseY - rowsTop) / TREE_ROW
        if (offset >= visibleTreeRows()) return null
        return treeRows.getOrNull(treeScroll + offset)
    }

    private fun amountLabel(): String = "x$treeAmount"

    private fun treeControlLabel(control: TreeControl): String = when (control) {
        TreeControl.TRACK -> if (trackedHere()) "untrack" else "track"
        TreeControl.LESS -> "-"
        TreeControl.MORE -> "+"
    }

    private fun treeControlWidth(control: TreeControl): Int = when (control) {
        TreeControl.TRACK -> font.width(treeControlLabel(control)) + 8
        TreeControl.LESS, TreeControl.MORE -> BUTTON
    }

    private fun treeControlX(control: TreeControl): Int {
        val trackX = panelX + PADDING
        val lessX = trackX + treeControlWidth(TreeControl.TRACK) + 8 + font.width(amountLabel())
        return when (control) {
            TreeControl.TRACK -> trackX
            TreeControl.LESS -> lessX
            TreeControl.MORE -> lessX + BUTTON + 2
        }
    }

    private fun treeControlAt(mouseX: Int, mouseY: Int): TreeControl? {
        if (mouseY !in bodyTop until bodyTop + HEADER_HEIGHT) return null
        return TreeControl.entries.firstOrNull { mouseX in treeControlX(it) until treeControlX(it) + treeControlWidth(it) }
    }

    private fun drawHeader(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val top = panelY + PADDING
        val hoveredButton = headerButtonAt(mouseX, mouseY)
        for (button in HeaderButton.entries) {
            if (!headerButtonShown(button)) continue
            val left = headerButtonX(button)
            val buttonWidth = headerButtonWidth(button)
            graphics.fill(left, top, left + buttonWidth, top + HEADER_HEIGHT, if (button == hoveredButton) UiTheme.hover else UiTheme.raised)
            val glyph = headerButtonLabel(button)
            graphics.text(font, glyph, left + (buttonWidth - font.width(glyph)) / 2, top + 3,
                if (button == hoveredButton) UiTheme.text else UiTheme.secondary, false)
        }
        val query = history.current.query
        val rightEdge = if (headerButtonShown(HeaderButton.TREE)) headerButtonX(HeaderButton.TREE) else headerButtonX(HeaderButton.PREVIOUS)
        val pageX = if (treeMode) rightEdge else {
            val pageLabel = "${history.current.page + 1}/${pages.size.coerceAtLeast(1)}"
            (rightEdge - 4 - font.width(pageLabel)).also { graphics.text(font, pageLabel, it, top + 3, UiTheme.muted, false) }
        }
        val titleX = if (history.canGoBack) headerButtonX(HeaderButton.BACK) + BUTTON + 4 else panelX + PADDING
        val title = "${query.mode.label}: ${RepoItemStacks.displayName(index, query.itemId)}"
        graphics.text(font, font.plainSubstrByWidth(title, (pageX - 6 - titleX).coerceAtLeast(0)), titleX, top + 3, UiTheme.text, false)
    }

    private fun drawView(graphics: GuiGraphicsExtractor, placedView: PlacedView) {
        val view = placedView.view
        val x = placedView.x
        val y = placedView.y
        graphics.fill(x, y, x + RecipeLayouts.WIDTH, y + view.height, UiTheme.raised)
        graphics.text(font, view.kind.label, x + 4, y + 2, UiTheme.muted, false)
        view.arrow?.let { drawArrow(graphics, x + it.x, y + it.y) }
        for (text in view.texts) graphics.text(font, text.text, x + text.x, y + text.y, UiTheme.secondary, false)
        for (slot in view.slots) {
            val slotX = x + slot.x
            val slotY = y + slot.y
            graphics.fill(slotX, slotY, slotX + RecipeLayouts.SLOT, slotY + RecipeLayouts.SLOT, UiTheme.input)
            val ingredient = slot.ingredient ?: continue
            val stack = RepoItemStacks.stack(index, ingredient.id)
            graphics.item(stack, slotX + 1, slotY + 1)
            RecipeLayouts.countLabel(ingredient.count)?.let { graphics.itemDecorations(font, stack, slotX + 1, slotY + 1, it) }
        }
    }

    private fun drawArrow(graphics: GuiGraphicsExtractor, x: Int, y: Int) {
        val color = UiTheme.secondary
        graphics.fill(x + 2, y + 8, x + 12, y + 10, color)
        for (step in 0 until 4) graphics.fill(x + 12 + step, y + 5 + step, x + 13 + step, y + 13 - step, color)
    }

    private fun headerButtonShown(button: HeaderButton): Boolean = when (button) {
        HeaderButton.BACK -> history.canGoBack
        HeaderButton.PREVIOUS, HeaderButton.NEXT -> !treeMode
        HeaderButton.TREE -> canTree()
    }

    private fun headerButtonLabel(button: HeaderButton): String = when (button) {
        HeaderButton.NEXT -> ">"
        HeaderButton.TREE -> if (treeMode) "recipes" else "tree"
        HeaderButton.BACK, HeaderButton.PREVIOUS -> "<"
    }

    private fun headerButtonWidth(button: HeaderButton): Int =
        if (button == HeaderButton.TREE) font.width(headerButtonLabel(button)) + 8 else BUTTON

    private fun headerButtonX(button: HeaderButton): Int = when (button) {
        HeaderButton.BACK -> panelX + PADDING
        HeaderButton.PREVIOUS -> panelX + panelWidth - PADDING - 2 * BUTTON - 2
        HeaderButton.NEXT -> panelX + panelWidth - PADDING - BUTTON
        HeaderButton.TREE -> if (treeMode) panelX + panelWidth - PADDING - headerButtonWidth(button)
        else headerButtonX(HeaderButton.PREVIOUS) - 2 - headerButtonWidth(button)
    }

    private fun headerButtonAt(mouseX: Int, mouseY: Int): HeaderButton? {
        val top = panelY + PADDING
        if (mouseY !in top until top + HEADER_HEIGHT) return null
        return HeaderButton.entries.firstOrNull { button ->
            headerButtonShown(button) && mouseX in headerButtonX(button) until headerButtonX(button) + headerButtonWidth(button)
        }
    }

    private fun tabContains(tab: Tab, mouseX: Int, mouseY: Int): Boolean =
        mouseX in tab.x until tab.x + tab.width && mouseY in tab.y until tab.y + TAB_ROW - 2

    private fun panelContains(mouseX: Int, mouseY: Int): Boolean =
        mouseX in panelX until panelX + panelWidth && mouseY in panelY until panelY + panelHeight

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val x = event.x().roundToInt()
        val y = event.y().roundToInt()
        val button = when (event.button()) {
            InputConstants.MOUSE_BUTTON_LEFT -> OverlayButton.LEFT
            InputConstants.MOUSE_BUTTON_RIGHT -> OverlayButton.RIGHT
            else -> return super.mouseClicked(event, doubleClick)
        }
        if (ItemList.showsList) {
            when (val result = ItemList.panel.click(x, y, button, canFocusSearch = true)) {
                PanelClick.Ignored -> Unit
                PanelClick.Handled -> return true
                is PanelClick.Open -> {
                    navigate(result.query)
                    return true
                }
            }
        }
        if (!panelContains(x, y)) return super.mouseClicked(event, doubleClick)
        when (headerButtonAt(x, y)) {
            HeaderButton.BACK -> back()
            HeaderButton.PREVIOUS -> turnPage(-1)
            HeaderButton.NEXT -> turnPage(1)
            HeaderButton.TREE -> toggleTreeMode()
            null -> if (treeMode) clickTree(x, y, button) else {
                tabs.firstOrNull { tabContains(it, x, y) }?.let { selectKind(it.kind) }
                slotUnder(x, y)?.let { navigate(RecipeQuery(it, if (button == OverlayButton.LEFT) RecipeMode.RECIPES else RecipeMode.USAGES)) }
            }
        }
        return true
    }

    private fun clickTree(x: Int, y: Int, button: OverlayButton) {
        when (treeControlAt(x, y)) {
            TreeControl.TRACK -> toggleTracked()
            TreeControl.LESS -> changeAmount(-1)
            TreeControl.MORE -> changeAmount(1)
            null -> {
                val row = treeRowAt(x, y) ?: return
                when {
                    button == OverlayButton.LEFT && row.expandable -> toggleExpanded(row)
                    navigable(row.node.itemId) ->
                        navigate(RecipeQuery(row.node.itemId, if (button == OverlayButton.LEFT) RecipeMode.RECIPES else RecipeMode.USAGES))
                }
            }
        }
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        val x = mouseX.roundToInt()
        val y = mouseY.roundToInt()
        if (ItemList.showsList && ItemList.panel.scroll(x, y, scrollY)) return true
        if (!panelContains(x, y) || scrollY == 0.0) return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
        val step = if (scrollY > 0) -1 else 1
        if (treeMode) treeScroll = (treeScroll + step).coerceIn(0, maxTreeScroll()) else turnPage(step)
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (ItemList.showsList) {
            val search = KeyPressEvent(event)
            ItemList.panel.search.handleKey(search, "")
            if (search.consumed) return true
        }
        val handled = when (ItemList.key(event)) {
            ItemListKey.RECIPE -> openHovered(RecipeMode.RECIPES)
            ItemListKey.USAGE -> openHovered(RecipeMode.USAGES)
            ItemListKey.FAVOURITE -> favouriteHovered()
            ItemListKey.TOGGLE -> {
                ItemList.toggleHidden()
                true
            }
            null -> false
        }
        if (handled) return true
        if (minecraft.options.keyInventory.matches(event)) {
            onClose()
            return true
        }
        when (event.key()) {
            InputConstants.KEY_BACKSPACE -> back()
            InputConstants.KEY_LEFT -> turnPage(-1)
            InputConstants.KEY_RIGHT -> turnPage(1)
            else -> return super.keyPressed(event)
        }
        return true
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (!ItemList.showsList || !ItemList.panel.search.active) return super.charTyped(event)
        if (event.isAllowedChatCharacter) ItemList.panel.type(event.codepointAsString())
        return true
    }

    private fun openHovered(mode: RecipeMode): Boolean {
        val id = hoveredId() ?: return false
        navigate(RecipeQuery(id, mode))
        return true
    }

    private fun favouriteHovered(): Boolean {
        val id = ItemList.panel.hoveredItem.takeIf { ItemList.showsList } ?: return false
        ItemList.toggleFavourite(id)
        return true
    }

    private fun hoveredId(): String? = hovered?.ingredient?.id?.takeIf(::navigable)
        ?: hoveredTreeRow?.node?.itemId?.takeIf(::navigable)
        ?: ItemList.panel.hoveredItem.takeIf { ItemList.showsList }

    private fun slotUnder(x: Int, y: Int): String? = placed.firstNotNullOfOrNull { view ->
        view.view.slotAt(x - view.x, y - view.y)?.ingredient?.id
    }?.takeIf(::navigable)

    private fun navigable(id: String): Boolean = id != NeuIngredient.COINS && index.item(id) != null

    private companion object {
        const val MARGIN = 8
        const val PADDING = 6
        const val HEADER_HEIGHT = 14
        const val TAB_ROW = 14
        const val BUTTON = 14
        const val GAP = 6
        const val TREE_ROW = 18
        const val TREE_INDENT = 8
        const val AMOUNT_SHIFT_STEP = 10L
    }
}
