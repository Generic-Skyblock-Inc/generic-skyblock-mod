package dev.gsm.features.general.itemlist

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.repo.NeuIngredient
import dev.gsm.core.repo.NeuRecipe
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.general.crafthelper.CraftHelper
import dev.gsm.features.overlay.OverlayButton
import dev.gsm.ui.skija.UiTheme
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.ConfirmLinkScreen
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import java.net.URI

internal class RecipeButton<T>(val action: T, val x: Int, val y: Int, val width: Int, val label: String, val height: Int = HEIGHT) {
    fun contains(mouseX: Int, mouseY: Int): Boolean = mouseX in x until x + width && mouseY in y until y + height

    fun draw(graphics: GuiGraphicsExtractor, font: Font, mouseX: Int, mouseY: Int, selected: Boolean = false) {
        val hovered = contains(mouseX, mouseY)
        val background = when {
            selected -> UiTheme.selected
            hovered -> UiTheme.hover
            else -> UiTheme.raised
        }
        graphics.fill(x, y, x + width, y + height, background)
        if (selected) graphics.fill(x, y + height - 1, x + width, y + height, UiTheme.accent)
        val textY = y + (height - font.lineHeight + 1) / 2
        graphics.text(font, label, x + (width - font.width(label)) / 2, textY, if (selected || hovered) UiTheme.text else UiTheme.secondary, false)
    }

    companion object {
        const val HEIGHT = 14
    }
}

internal class RecipeScreen(
    private val index: NeuRepoIndex,
    initial: RecipeQuery,
    private val parent: Screen?,
) : Screen(Component.literal("recipes")) {
    private class PlacedView(val view: RecipeView, val x: Int, val y: Int)

    private enum class HeaderAction { BACK, TREE, PREVIOUS, NEXT }

    private val history = RecipeHistory(initial)
    private var views: List<RecipeView> = emptyList()
    private var pages: List<IntRange> = emptyList()
    private var placed: List<PlacedView> = emptyList()
    private var tabs: List<RecipeButton<RecipeKind>> = emptyList()
    private var headerButtons: List<RecipeButton<HeaderAction>> = emptyList()
    private var tree: CraftTreePane? = null
    private var treeAvailable = false
    private var panelX = 0
    private var panelY = 0
    private var panelWidth = 0
    private var panelHeight = 0
    private var bodyTop = 0
    private var recipeScroll = 0
    private var pageLabel = ""
    private var pageX = 0
    private var titleText = ""
    private var titleX = 0

    private val bodyLeft: Int get() = panelX + PADDING
    private val bodyRight: Int get() = panelX + panelWidth - PADDING
    private val bodyBottom: Int get() = panelY + panelHeight - PADDING

    override fun init() {
        if (!ItemList.enabled) return
        panelWidth = RecipeLayouts.WIDTH + 2 * PADDING
        val centered = ((width - panelWidth) / 2).coerceAtLeast(MARGIN)
        val spaceForList = ItemListLogic.GAP + ItemListLogic.MARGIN + 2 * ItemListLogic.PADDING + ItemListLogic.MIN_COLUMNS * ItemListLogic.CELL
        val withSidebar = width - panelWidth - spaceForList
        panelX = if (ItemList.showsList && withSidebar >= MARGIN) minOf(centered, withSidebar) else centered
        panelY = MARGIN
        panelHeight = (height - 2 * MARGIN).coerceAtLeast(0)
        refresh()
    }

    override fun isPauseScreen(): Boolean = false

    override fun onClose() {
        minecraft.gui.setScreen(parent)
    }

    override fun removed() {
        ItemList.hidePanel()
        super.removed()
    }

    private fun refresh() {
        val entry = history.current
        val query = entry.query
        val recipes = RecipeLookup.find(index, query)
        val kinds = RecipeLookup.kinds(recipes)
        val kind = entry.kind?.takeIf { it in kinds } ?: kinds.firstOrNull()
        entry.kind = kind
        views = RecipeLookup.ofKind(recipes, kind).map(::layoutView)
        treeAvailable = query.mode == RecipeMode.RECIPES && CraftHelper.enabled && CraftHelper.canTrack(index, query.itemId)
        tree = tree?.takeIf { treeAvailable }?.let { if (it.itemId == query.itemId) it else CraftTreePane(index, font, query.itemId) }
        val tabsTop = panelY + PADDING + RecipeButton.HEIGHT + 2
        tabs = if (kinds.size > 1 && tree == null) {
            val widths = kinds.map { font.width(it.label) + 8 }
            RecipeLayouts.flow(widths, RecipeLayouts.WIDTH, 2).mapIndexed { i, position ->
                RecipeButton(kinds[i], bodyLeft + position.x, tabsTop + position.row * TAB_ROW, widths[i], kinds[i].label, TAB_ROW - 2)
            }
        } else emptyList()
        bodyTop = (tabs.maxOfOrNull { it.y + TAB_ROW } ?: tabsTop) + 2
        tree?.layout(bodyLeft, bodyTop, bodyRight, bodyBottom)
        pages = RecipeLayouts.pages(views.map { it.height }, bodyBottom - bodyTop, GAP)
        entry.page = entry.page.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        showPage()
    }

    private fun layoutView(recipe: NeuRecipe): RecipeView {
        val view = RecipeLayouts.layout(recipe) { RepoItemStacks.displayName(index, it) }
        if (view.kind == RecipeKind.INFO || view.kind == RecipeKind.REFORGE) {
            return RecipeLayouts.wrapDetails(view) { text ->
                font.splitter.splitLines(text, RecipeLayouts.WIDTH - 2 * PADDING, Style.EMPTY).map { it.string }
            }
        }
        return view.copy(texts = view.texts.map { it.copy(text = font.plainSubstrByWidth(it.text, RecipeLayouts.WIDTH - it.x - PADDING)) })
    }

    private fun showPage() {
        var y = bodyTop
        placed = pages.getOrNull(history.current.page)
            ?.map { i -> PlacedView(views[i], bodyLeft, y).also { y += views[i].height + GAP } }
            .orEmpty()
        recipeScroll = 0
        layoutHeader()
    }

    private fun layoutHeader() {
        val entry = history.current
        val top = panelY + PADDING
        val buttons = ArrayList<RecipeButton<HeaderAction>>()
        var edge = bodyRight + 2
        fun addFromRight(action: HeaderAction, label: String, width: Int = RecipeButton.HEIGHT) {
            edge -= width + 2
            buttons += RecipeButton(action, edge, top, width, label)
        }
        if (tree == null) {
            addFromRight(HeaderAction.NEXT, ">")
            addFromRight(HeaderAction.PREVIOUS, "<")
        }
        if (treeAvailable) {
            val label = if (tree == null) "tree" else "recipes"
            addFromRight(HeaderAction.TREE, label, font.width(label) + 8)
        }
        pageLabel = "${entry.page + 1}/${pages.size.coerceAtLeast(1)}"
        pageX = if (tree == null) edge - 4 - font.width(pageLabel) else edge
        titleX = bodyLeft
        if (history.canGoBack) {
            buttons += RecipeButton(HeaderAction.BACK, bodyLeft, top, RecipeButton.HEIGHT, "<")
            titleX += RecipeButton.HEIGHT + 4
        }
        val title = "${entry.query.mode.label}: ${RepoItemStacks.displayName(index, entry.query.itemId)}"
        titleText = font.plainSubstrByWidth(title, (pageX - 6 - titleX).coerceAtLeast(0))
        headerButtons = buttons
    }

    private fun press(action: HeaderAction) {
        when (action) {
            HeaderAction.BACK -> if (history.back()) refresh()
            HeaderAction.TREE -> {
                tree = if (tree == null) CraftTreePane(index, font, history.current.query.itemId) else null
                refresh()
            }
            HeaderAction.PREVIOUS -> turnPage(-1)
            HeaderAction.NEXT -> turnPage(1)
        }
    }

    private fun navigate(query: RecipeQuery) {
        if (query == history.current.query || !navigable(query.itemId) || !ItemList.hasRecipes(index, query)) return
        history.open(query)
        refresh()
    }

    private fun turnPage(step: Int) {
        if (tree != null) return
        val entry = history.current
        val next = (entry.page + step).coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        if (next == entry.page) return
        entry.page = next
        showPage()
    }

    private fun selectKind(kind: RecipeKind) {
        val entry = history.current
        if (entry.kind == kind) return
        entry.kind = kind
        entry.page = 0
        refresh()
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        if (!ItemList.enabled) {
            onClose()
            return
        }
        super.extractRenderState(graphics, mouseX, mouseY, a)
        graphics.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, UiTheme.panel)
        graphics.outline(panelX, panelY, panelWidth, panelHeight, UiTheme.outline)
        for (button in headerButtons) button.draw(graphics, font, mouseX, mouseY)
        val textY = panelY + PADDING + 3
        graphics.text(font, titleText, titleX, textY, UiTheme.text, false)
        val tree = tree
        if (tree == null) {
            graphics.text(font, pageLabel, pageX, textY, UiTheme.muted, false)
            drawRecipes(graphics, mouseX, mouseY)
        } else {
            tree.render(graphics, mouseX, mouseY)
        }
        if (ItemList.showsList) ItemList.panel.render(graphics, width, height, panelX + panelWidth, mouseX, mouseY, index)
        else ItemList.hidePanel()
    }

    private fun drawRecipes(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        for (tab in tabs) tab.draw(graphics, font, mouseX, mouseY, selected = tab.action == history.current.kind)
        if (bodyTop < bodyBottom) {
            graphics.enableScissor(bodyLeft, bodyTop, bodyRight, bodyBottom)
            try {
                for (view in placed) drawView(graphics, view)
            } finally {
                graphics.disableScissor()
            }
        }
        val slot = recipeSlotAt(mouseX, mouseY) ?: return
        val ingredient = slot.ingredient ?: return
        graphics.setComponentTooltipForNextFrame(font, RepoItemStacks.tooltip(index, ingredient.id, ingredient.count, slot.note), mouseX, mouseY)
    }

    private fun drawView(graphics: GuiGraphicsExtractor, placedView: PlacedView) {
        val view = placedView.view
        val x = placedView.x
        val y = placedView.y - recipeScroll
        graphics.fill(x, y, x + RecipeLayouts.WIDTH, y + view.height, UiTheme.raised)
        graphics.text(font, view.kind.label, x + 4, y + 2, UiTheme.muted, false)
        view.arrow?.let { drawArrow(graphics, x + it.x, y + it.y) }
        for (text in view.texts) {
            graphics.text(font, text.text, x + text.x, y + text.y, if (text.link == null) UiTheme.secondary else UiTheme.accent, false)
        }
        for (slot in view.slots) {
            val slotX = x + slot.x
            val slotY = y + slot.y
            graphics.fill(slotX, slotY, slotX + RecipeLayouts.SLOT, slotY + RecipeLayouts.SLOT, UiTheme.input)
            val ingredient = slot.ingredient ?: continue
            val stack = RepoItemStacks.stack(index, ingredient.id)
            graphics.item(stack, slotX + 1, slotY + 1)
            slot.countLabel?.let { graphics.itemDecorations(font, stack, slotX + 1, slotY + 1, it) }
        }
    }

    private fun drawArrow(graphics: GuiGraphicsExtractor, x: Int, y: Int) {
        val color = UiTheme.secondary
        graphics.fill(x + 2, y + 8, x + 12, y + 10, color)
        for (step in 0 until 4) graphics.fill(x + 12 + step, y + 5 + step, x + 13 + step, y + 13 - step, color)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (!ItemList.enabled) return false
        val button = event.overlayButton() ?: return super.mouseClicked(event, doubleClick)
        val x = event.x().toInt()
        val y = event.y().toInt()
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
        val header = headerButtons.firstOrNull { it.contains(x, y) }
        val tab = tabs.firstOrNull { it.contains(x, y) }
        val link = if (button == OverlayButton.LEFT) linkAt(x, y) else null
        val tree = tree
        when {
            header != null -> press(header.action)
            tree != null -> tree.click(x, y, button)?.let(::navigate)
            tab != null -> selectKind(tab.action)
            link != null -> ConfirmLinkScreen.confirmLinkNow(this, link, false)
            else -> recipeSlotAt(x, y)?.ingredient?.let { navigate(RecipeQuery(it.id, RecipeMode.clickedWith(button))) }
        }
        return true
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (!ItemList.enabled) return false
        val x = mouseX.toInt()
        val y = mouseY.toInt()
        if (ItemList.showsList && ItemList.panel.scroll(x, y, scrollY)) return true
        if (!panelContains(x, y) || scrollY == 0.0) return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
        val step = if (scrollY > 0) -1 else 1
        val tree = tree
        if (tree != null) {
            tree.scroll(step)
        } else {
            val previous = recipeScroll
            val bottom = placed.lastOrNull()?.let { it.y + it.view.height } ?: bodyTop
            recipeScroll = (recipeScroll + step * RecipeLayouts.SLOT).coerceIn(0, (bottom - bodyBottom).coerceAtLeast(0))
            if (recipeScroll == previous) turnPage(step)
        }
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (!ItemList.enabled) return false
        val listShown = ItemList.showsList
        if (listShown) {
            val search = KeyPressEvent(event)
            ItemList.panel.search.handleKey(search, "")
            if (search.consumed) return true
        }
        if (ItemList.handleKey(event, listShown, ::hoveredItem, ::navigate)) {
            if (listShown != ItemList.showsList) init()
            return true
        }
        if (minecraft.options.keyInventory.matches(event)) {
            onClose()
            return true
        }
        when (event.key()) {
            InputConstants.KEY_BACKSPACE -> press(HeaderAction.BACK)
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

    private fun hoveredItem(x: Int, y: Int): String? {
        val tree = tree
        val id = if (tree != null) tree.itemAt(x, y) else recipeSlotAt(x, y)?.ingredient?.id
        return id?.takeIf(::navigable)
    }

    private fun linkAt(x: Int, y: Int): URI? {
        if (y !in bodyTop until bodyBottom) return null
        return placed.firstNotNullOfOrNull { view ->
            view.view.texts.firstOrNull { text ->
                text.link != null && y - view.y + recipeScroll in text.y until text.y + RecipeLayouts.LINE &&
                    x - view.x in text.x until text.x + font.width(text.text)
            }?.link
        }
    }

    private fun recipeSlotAt(x: Int, y: Int): RecipeSlot? {
        if (y !in bodyTop until bodyBottom) return null
        return placed.firstNotNullOfOrNull { view -> view.view.slotAt(x - view.x, y - view.y + recipeScroll) }
    }

    private fun panelContains(x: Int, y: Int): Boolean = x in panelX until panelX + panelWidth && y in panelY until panelY + panelHeight

    private fun navigable(id: String): Boolean = id != NeuIngredient.COINS && index.item(id) != null

    private companion object {
        const val MARGIN = 8
        const val PADDING = 6
        const val TAB_ROW = 14
        const val GAP = 6
    }
}
