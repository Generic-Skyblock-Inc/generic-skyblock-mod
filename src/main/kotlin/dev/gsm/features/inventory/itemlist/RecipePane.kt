package dev.gsm.features.inventory.itemlist

import dev.gsm.GsmMod
import dev.gsm.core.data.PriceService
import dev.gsm.core.repo.NeuIngredient
import dev.gsm.core.repo.NeuItemIds
import dev.gsm.core.repo.NeuRecipe
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.inventory.WikiLookup
import dev.gsm.features.inventory.crafthelper.CraftHelper
import dev.gsm.features.inventory.crafthelper.CraftMaterials
import dev.gsm.features.inventory.crafthelper.CraftRecipes
import dev.gsm.features.general.navigation.NavTarget
import dev.gsm.features.general.navigation.Navigation
import dev.gsm.features.general.navigation.NavigationLogic
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.roundedFill
import dev.gsm.ui.skija.roundedOutline
import dev.gsm.util.ClientFeedback
import dev.gsm.util.LegacyText
import dev.gsm.util.OverlayButton
import dev.gsm.util.formatCoins
import dev.gsm.ui.skija.UiTheme
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items

internal sealed interface PaneClick {
    data object Ignored : PaneClick
    data object Handled : PaneClick
    data class Open(val query: RecipeQuery) : PaneClick
    data class Craft(val command: String) : PaneClick
    data class Navigate(val target: NavTarget) : PaneClick
}

internal class RecipePane(
    val index: NeuRepoIndex,
    initial: RecipeQuery,
    private val font: Font,
) {
    private class PlacedView(
        val view: RecipeView,
        val x: Int,
        val y: Int,
        val cardTop: Int,
        val cardHeight: Int,
        val craft: RecipeButton<String>?,
        val nav: RecipeButton<NavTarget>?,
        val cost: RecipeCost?,
    )

    private enum class HeaderAction { BACK, RECIPES, USAGES, TREE, PREVIOUS, NEXT, MARKET, WIKI, POTION, NAV }

    private val history = RecipeHistory(initial)
    private var kinds: List<RecipeKind> = emptyList()
    private var views: List<RecipeView> = emptyList()
    private var pages: List<IntRange> = emptyList()
    private var placed: List<PlacedView> = emptyList()
    private var tabs: List<RecipeButton<RecipeKind>> = emptyList()
    private var headerButtons: List<RecipeButton<HeaderAction>> = emptyList()
    private var tree: CraftTreePane? = null
    private var treeAvailable = false
    private var areaTop = 0
    private var maxHeight = 0
    private var screenHeight = 0
    private var hasUsages = false
    private var bodyTop = 0
    private var recipeScroll
        get() = history.current.recipeScroll
        set(value) { history.current.recipeScroll = value }
    private val wheel = WheelSteps()
    private var prices: PriceService.Snapshot? = null
    private var craftRecipes: CraftRecipes? = null
    private var recipeCount = 0
    private var titleLeft = 0
    private var itemLookup: ItemLookup? = null
    private var navTarget: NavTarget? = null
    private var locationLine: String? = null
    private var pageLabel = ""
    private var pageX = 0
    private var titleText = ""
    private var titleColor = UiTheme.text
    private var subtitle = ""

    var x = 0
        private set
    var y = 0
        private set
    var height = 0
        private set
    val width: Int = WIDTH

    val query: RecipeQuery get() = history.current.query

    private val panelTop: Int get() = y + TAB_HEIGHT
    private val titleTop: Int get() = panelTop + PADDING
    private val pagerY: Int get() = panelTop - RecipeButton.HEIGHT - PAGER_INSET
    private val controlsY: Int get() = titleTop + TITLE_HEIGHT + TITLE_GAP
    private val bodyLeft: Int get() = x + PADDING
    private val bodyRight: Int get() = x + width - PADDING
    private val bodyBottom: Int get() = y + height - PADDING

    fun layout(x: Int, top: Int, maxHeight: Int, screenHeight: Int) {
        this.x = x
        this.screenHeight = screenHeight
        areaTop = top
        this.maxHeight = maxHeight.coerceAtLeast(0)
        refresh()
    }

    fun contains(mouseX: Int, mouseY: Int): Boolean = mouseX in x until x + width && mouseY in y until y + height

    fun navigate(query: RecipeQuery) {
        if (query == this.query && history.current.treeMode && query.mode == RecipeMode.RECIPES) {
            history.current.treeMode = false
            refresh()
        } else if (history.open(query)) refresh()
    }

    fun back() {
        if (history.back()) refresh()
    }

    fun forward() {
        if (history.forward()) refresh()
    }

    fun turnPage(step: Int) {
        if (tree != null) return
        val entry = history.current
        val next = (entry.page + step).coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        if (next == entry.page) return
        entry.page = next
        recipeScroll = 0
        showPage()
    }

    fun render(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val snapshot = GsmMod.prices.currentSnapshot()
        if (snapshot !== prices) {
            updatePrices(snapshot)
            showPage()
        }
        val selected = history.current.kind
        for (tab in tabs) if (tab.action != selected) drawTab(graphics, tab, false, mouseX, mouseY)
        drawPanel(graphics)
        tabs.firstOrNull { it.action == selected }?.let { drawTab(graphics, it, true, mouseX, mouseY) }
        if (pageLabel.isNotEmpty()) drawPagerTab(graphics)
        for (button in headerButtons) button.draw(graphics, font, mouseX, mouseY, selected = selected(button.action), enabled = available(button.action))
        graphics.item(RepoItemStacks.stack(index, query.itemId), titleLeft, titleTop + 1)
        graphics.text(font, titleText, titleLeft + ICON_SPACE, if (subtitle.isEmpty()) titleTop + LINE / 2 else titleTop, titleColor, false)
        graphics.text(font, subtitle, titleLeft + ICON_SPACE, titleTop + LINE, UiTheme.muted, false)
        val tree = tree
        if (tree == null) {
            graphics.text(font, pageLabel, pageX, pagerY + 3, UiTheme.muted, false)
            if (placed.isEmpty()) drawEmpty(graphics) else drawRecipes(graphics, mouseX, mouseY)
        } else {
            tree.render(graphics, mouseX, mouseY)
        }
        if (titleContains(mouseX, mouseY) && index.item(query.itemId) != null) {
            graphics.setComponentTooltipForNextFrame(font, RepoItemStacks.tooltip(index, query.itemId) + ItemList.actionHint(), mouseX, mouseY)
        }
        headerButtons.firstOrNull { it.action == HeaderAction.NAV && it.contains(mouseX, mouseY) }?.let {
            navTarget?.let { target ->
                graphics.setComponentTooltipForNextFrame(font, listOf(Component.literal(NavigationLogic.tooltipLabel(target))), mouseX, mouseY)
            }
        }
        headerButtons.firstOrNull { it.action == HeaderAction.BACK && it.contains(mouseX, mouseY) }?.let {
            history.previous?.let { previous ->
                val name = RepoItemStacks.displayName(index, previous.query.itemId)
                graphics.setComponentTooltipForNextFrame(font, listOf(Component.literal("Back to $name")), mouseX, mouseY)
            }
        }
        headerButtons.firstOrNull { it.action == HeaderAction.MARKET && it.contains(mouseX, mouseY) }?.let {
            val market = if (itemLookup?.bazaarProduct != null) "Open in the Bazaar" else "Open in the Auction House"
            graphics.setComponentTooltipForNextFrame(font, listOf(Component.literal(market)), mouseX, mouseY)
        }
        tabs.firstOrNull { it.contains(mouseX, mouseY) }?.let {
            graphics.setComponentTooltipForNextFrame(font, listOf(Component.literal(it.label)), mouseX, mouseY)
        }
    }

    fun click(mouseX: Int, mouseY: Int, button: OverlayButton): PaneClick {
        if (!contains(mouseX, mouseY)) return PaneClick.Ignored
        tabs.firstOrNull { it.contains(mouseX, mouseY) }?.let {
            if (button == OverlayButton.LEFT) selectKind(it.action)
            return PaneClick.Handled
        }
        headerButtons.firstOrNull { it.contains(mouseX, mouseY) }?.let {
            if (button == OverlayButton.LEFT && available(it.action)) {
                if (it.action == HeaderAction.NAV) return navTarget?.let(PaneClick::Navigate) ?: PaneClick.Handled
                val mode = when (it.action) {
                    HeaderAction.RECIPES -> RecipeMode.RECIPES
                    HeaderAction.USAGES -> RecipeMode.USAGES
                    else -> null
                }
                if (mode != null) return PaneClick.Open(RecipeQuery(query.itemId, mode))
                press(it.action)
            }
            return PaneClick.Handled
        }
        val tree = tree
        if (tree != null) return tree.click(mouseX, mouseY, button)?.let(PaneClick::Open) ?: PaneClick.Handled
        if (button == OverlayButton.LEFT) craftButtonAt(mouseX, mouseY)?.let { return PaneClick.Craft(it.action) }
        if (button == OverlayButton.LEFT) navButtonAt(mouseX, mouseY)?.let { return PaneClick.Navigate(it.action) }
        val ingredient = recipeSlotAt(mouseX, mouseY)?.ingredient?.takeIf { navigable(it.id) } ?: return PaneClick.Handled
        return PaneClick.Open(RecipeQuery(ingredient.id, RecipeMode.clickedWith(button)))
    }

    fun scroll(mouseX: Int, mouseY: Int, amount: Double): Boolean {
        if (!contains(mouseX, mouseY) || amount == 0.0) return false
        val step = -wheel.take(amount)
        if (step == 0) return true
        val tree = tree
        if (tree != null) {
            tree.scroll(step)
        } else if (mouseY < panelTop && kinds.size > 1) {
            val current = kinds.indexOf(history.current.kind)
            selectKind(kinds[(current + step).coerceIn(0, kinds.size - 1)])
        } else {
            val previous = recipeScroll
            val bottom = placed.lastOrNull()?.let { it.y + it.view.height } ?: bodyTop
            recipeScroll = (recipeScroll + step * RecipeLayouts.SLOT).coerceIn(0, (bottom - bodyBottom).coerceAtLeast(0))
            if (recipeScroll == previous) turnPage(step)
        }
        return true
    }

    fun hoveredItem(mouseX: Int, mouseY: Int): String? {
        if (!contains(mouseX, mouseY)) return null
        val tree = tree
        val id = when {
            titleContains(mouseX, mouseY) -> query.itemId
            tree != null -> tree.itemAt(mouseX, mouseY)
            else -> recipeSlotAt(mouseX, mouseY)?.ingredient?.id
        }
        return id?.takeIf(::navigable)
    }

    private fun titleContains(mouseX: Int, mouseY: Int): Boolean =
        mouseX in titleLeft until titleLeft + ICON_SPACE + font.width(titleText) && mouseY in titleTop until titleTop + TITLE_HEIGHT

    private fun refresh() {
        val entry = history.current
        val query = entry.query
        val usages = RecipeLookup.withoutHiddenOutputs(
            RecipeLookup.find(index, query.copy(mode = RecipeMode.USAGES)), AlphaItems.hiddenOnThisServer(index),
        )
        hasUsages = usages.isNotEmpty()
        val recipes = if (query.mode == RecipeMode.USAGES) usages else RecipeLookup.find(index, query)
        kinds = RecipeLookup.kinds(recipes)
        val kind = entry.kind?.takeIf { it in kinds } ?: kinds.firstOrNull()
        entry.kind = kind
        val shown = RecipeLookup.ofKind(recipes, kind)
        recipeCount = shown.size
        views = shown.map(::layoutView)
        treeAvailable = query.mode == RecipeMode.RECIPES && CraftHelper.enabled && CraftHelper.canTrack(index, query.itemId)
        tree = if (treeAvailable && entry.treeMode) CraftTreePane(index, font, entry) else null
        val item = index.item(query.itemId)
        navTarget = item?.let(NavigationLogic::targetForItem)
        locationLine = item?.location?.let { "Location: ${NavigationLogic.locationSummary(it)}" }
        updatePrices(GsmMod.prices.currentSnapshot())
        wheel.clear()
        height = minOf(maxHeight, TAB_HEIGHT + HEIGHT)
        y = ((screenHeight - HEIGHT) / 2 - TAB_HEIGHT).coerceIn(areaTop, areaTop + maxHeight - height)
        bodyTop = y + CHROME
        pages = RecipeLayouts.pages(views.map { it.height }, bodyBottom - bodyTop, GAP)
        if (query.mode == RecipeMode.USAGES && pages.size > 1 && kind in GRID_KINDS) {
            views = RecipeLayouts.outputGrids(shown, query.itemId, bodyBottom - bodyTop) { RepoItemStacks.displayName(index, it) }
            pages = views.indices.map { it..it }
        }
        tree?.layout(bodyLeft, bodyTop, bodyRight, bodyBottom)
        val tabWidth = if (kinds.isEmpty()) TAB_WIDTH else minOf(TAB_WIDTH, width / kinds.size)
        tabs = if (tree == null) kinds.mapIndexed { i, tabKind ->
            RecipeButton(tabKind, x + i * tabWidth, y, tabWidth, tabKind.label, TAB_HEIGHT)
        } else emptyList()
        entry.page = entry.page.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        showPage()
    }

    private fun layoutView(recipe: NeuRecipe): RecipeView {
        val view = RecipeLayouts.layout(recipe, { index.item(it)?.craftRequirements.orEmpty() }) { RepoItemStacks.displayName(index, it) }
        if (view.kind == RecipeKind.INFO || view.kind == RecipeKind.REFORGE) {
            return RecipeLayouts.wrapDetails(view) { text ->
                font.splitter.splitLines(text, RecipeLayouts.WIDTH - 2 * RecipeLayouts.INSET, Style.EMPTY).map { it.string }
            }
        }
        return view.copy(texts = view.texts.map { it.copy(text = font.fit(it.text, RecipeLayouts.WIDTH - it.x - RecipeLayouts.INSET)) })
    }

    private fun showPage() {
        var top = bodyTop
        placed = if (tree != null) emptyList() else views.singleOrNull()?.let { listOf(placeAlone(it)) } ?: pages.getOrNull(history.current.page)
            ?.map { i -> placeView(views[i], bodyLeft, top).also { top += views[i].height + GAP } }
            .orEmpty()
        if (tree == null) recipeScroll = recipeScroll.coerceIn(0, ((placed.lastOrNull()?.let { it.y + it.view.height } ?: bodyTop) - bodyBottom).coerceAtLeast(0))
        layoutHeader()
    }

    private fun placeAlone(view: RecipeView): PlacedView {
        val space = (bodyBottom - bodyTop - view.height).coerceAtLeast(0)
        return placeView(view, bodyLeft, bodyTop + if (view.arrow == null) 0 else space / 2, bodyTop, view.height + space)
    }

    private fun placeView(view: RecipeView, left: Int, top: Int, cardTop: Int = top, cardHeight: Int = view.height): PlacedView {
        val recipe = view.recipe as? NeuRecipe.Crafting
        val output = view.slots.lastOrNull().takeIf { view.arrow != null }
        val commandId = recipe?.takeIf { GsmMod.skyBlock.inSkyBlock }?.output?.id?.let(index::item)?.let(ViewRecipeCommand::command)
        val craft = if (commandId != null && output != null) {
            RecipeButton(commandId, left + BUTTON_X, top + output.y + (output.size - CRAFT_BUTTON) / 2, CRAFT_BUTTON, "+", CRAFT_BUTTON)
        } else null
        val navTarget = if (craft == null && output != null && Navigation.enabled && GsmMod.skyBlock.inSkyBlock) {
            NavigationLogic.targetForRecipe(index, view.recipe)
        } else null
        val nav = if (navTarget != null && output != null) {
            val navX = left + BUTTON_X
            val maxWidth = (left + RecipeLayouts.WIDTH - navX - 2).coerceAtLeast(CRAFT_BUTTON)
            val navWidth = minOf(font.width("Nav") + 6, maxWidth)
            RecipeButton(navTarget, navX, top + output.y + (output.size - CRAFT_BUTTON) / 2, navWidth, "Nav", CRAFT_BUTTON)
        } else null
        return PlacedView(view, left, top, cardTop, cardHeight, craft, nav, if (view.arrow == null) null else cost(view.recipe))
    }

    private fun layoutHeader() {
        val entry = history.current
        val buttons = ArrayList<RecipeButton<HeaderAction>>()
        var edge = bodyLeft
        fun buttonWidth(label: String) = maxOf(RecipeButton.HEIGHT, font.width(label) + 6)
        fun add(action: HeaderAction, label: String) {
            val width = buttonWidth(label)
            buttons += RecipeButton(action, edge, controlsY, width, label)
            edge += width + 2
        }
        titleLeft = bodyLeft
        if (history.canGoBack) {
            buttons += RecipeButton(HeaderAction.BACK, bodyLeft, titleTop + (TITLE_HEIGHT - RecipeButton.HEIGHT) / 2, RecipeButton.HEIGHT, "<")
            titleLeft += RecipeButton.HEIGHT + 4
        }
        var titleRight = bodyRight
        if (navTarget != null && Navigation.enabled && GsmMod.skyBlock.inSkyBlock) {
            val width = buttonWidth("Nav")
            buttons += RecipeButton(HeaderAction.NAV, bodyRight - width, titleTop, width, "Nav")
            titleRight -= width + 4
        }
        titleText = font.fit(RepoItemStacks.displayName(index, entry.query.itemId), titleRight - titleLeft - ICON_SPACE)
        titleColor = index.item(entry.query.itemId)?.let { ItemListLogic.enchantLine(it) ?: it.displayName }?.let(::legacyColor) ?: UiTheme.text
        subtitle = entry.kind?.takeIf { tree == null }?.let { if (recipeCount > 1) "${it.label} ($recipeCount)" else it.label }.orEmpty()
        val usages = hasUsages || query.mode == RecipeMode.USAGES
        if (usages || treeAvailable) add(HeaderAction.RECIPES, "Recipes")
        if (usages) add(HeaderAction.USAGES, "Usages")
        if (treeAvailable) add(HeaderAction.TREE, "Tree")
        val links = edge
        if (itemLookup != null) add(HeaderAction.WIKI, "Wiki")
        marketLabels()?.let { (long, short) -> add(HeaderAction.MARKET, if (edge + buttonWidth(long) <= bodyRight) long else short) }
        if (query.mode == RecipeMode.RECIPES && GsmMod.skyBlock.inSkyBlock && index.item(query.itemId)?.let(ViewRecipeCommand::potion) != null) {
            add(HeaderAction.POTION, "+")
        }
        val shift = bodyRight - (edge - 2)
        if (links > bodyLeft && shift > 0) buttons.replaceAll { button ->
            if (button.y != controlsY || button.x < links) button
            else RecipeButton(button.action, button.x + shift, button.y, button.width, button.label)
        }
        pageLabel = if (tree == null && pages.size > 1) "${entry.page + 1}/${pages.size}" else ""
        if (pageLabel.isNotEmpty()) {
            val arrowWidth = RecipeButton.HEIGHT
            pageX = bodyRight - arrowWidth - 4 - font.width(pageLabel)
            buttons += RecipeButton(HeaderAction.PREVIOUS, pageX - 4 - arrowWidth, pagerY, arrowWidth, "<")
            buttons += RecipeButton(HeaderAction.NEXT, bodyRight - arrowWidth, pagerY, arrowWidth, ">")
        }
        headerButtons = buttons
    }

    private fun legacyColor(formatted: String): Int? {
        val code = colorCode.find(formatted)?.groupValues?.get(1)?.single() ?: return null
        return LegacyText.rgb(code)?.let { 0xFF000000.toInt() or it }
    }

    private fun emptyLines(): List<Pair<String, Int>> {
        locationLine?.let { return listOf(it to UiTheme.secondary) }
        if (query.mode == RecipeMode.USAGES) return listOf("Not used in any recipe" to UiTheme.secondary)
        return listOf("No known recipe" to UiTheme.secondary, "check the wiki for sources" to UiTheme.muted)
    }

    private fun drawEmpty(graphics: GuiGraphicsExtractor) {
        graphics.roundedFill(bodyLeft, bodyTop, bodyRight, bodyBottom, UiTheme.raised)
        emptyLines().forEachIndexed { i, (text, color) ->
            graphics.text(font, font.fit(text, bodyRight - bodyLeft - 2 * CARD_INSET), bodyLeft + CARD_INSET, bodyTop + CARD_INSET + i * LINE, color, false)
        }
    }

    private fun updatePrices(snapshot: PriceService.Snapshot) {
        if (snapshot !== prices) craftRecipes = CraftRecipes(index) { CraftMaterials.buyPrice(snapshot, it) }
        prices = snapshot
        itemLookup = index.item(query.itemId)?.let { ItemLookup.from(it, snapshot.bazaar) }
    }

    private fun cost(recipe: NeuRecipe): RecipeCost? {
        val snapshot = prices ?: return null
        val recipes = craftRecipes ?: return null
        return RecipeCost.of(recipe, recipes::unitCost) { CraftMaterials.buyPrice(snapshot, it) }
    }

    private fun marketLabels(): Pair<String, String>? {
        val lookup = itemLookup?.takeIf { GsmMod.skyBlock.inSkyBlock } ?: return null
        if (lookup.bazaarProduct != null) return "Bazaar" to "BZ"
        val sold = prices?.let { snapshot -> NeuItemIds.marketCandidates(query.itemId).any { snapshot.lowestBinQuote(it) != null } } == true
        return if (sold) "Auction" to "AH" else null
    }

    private fun selected(action: HeaderAction): Boolean = when (action) {
        HeaderAction.RECIPES -> query.mode == RecipeMode.RECIPES && tree == null
        HeaderAction.USAGES -> query.mode == RecipeMode.USAGES
        HeaderAction.TREE -> tree != null
        else -> false
    }

    private fun available(action: HeaderAction): Boolean = when (action) {
        HeaderAction.PREVIOUS -> history.current.page > 0
        HeaderAction.NEXT -> history.current.page + 1 < pages.size
        else -> true
    }

    private fun press(action: HeaderAction) {
        when (action) {
            HeaderAction.WIKI -> itemLookup?.let(WikiLookup::open)
            HeaderAction.POTION -> index.item(query.itemId)?.let(ViewRecipeCommand::potion)?.let(ClientFeedback::sendServerCommand)
            HeaderAction.MARKET -> itemLookup?.let { ClientFeedback.sendServerCommand(it.marketCommand) }
            HeaderAction.BACK -> back()
            HeaderAction.TREE -> {
                history.current.treeMode = true
                refresh()
            }
            HeaderAction.PREVIOUS -> turnPage(-1)
            HeaderAction.NEXT -> turnPage(1)
            HeaderAction.NAV, HeaderAction.RECIPES, HeaderAction.USAGES -> Unit
        }
    }

    private fun selectKind(kind: RecipeKind) {
        val entry = history.current
        if (entry.kind == kind) return
        entry.kind = kind
        entry.page = 0
        entry.recipeScroll = 0
        refresh()
    }

    private fun drawPanel(graphics: GuiGraphicsExtractor) {
        RoundedBoxes.outlined(graphics, x, panelTop, x + width, y + height, UiTheme.panel, UiTheme.outline)
        if (tabs.isEmpty()) return
        graphics.fill(x, panelTop, x + PANEL_CORNER, panelTop + PANEL_CORNER, UiTheme.panel)
        graphics.fill(x, panelTop, x + PANEL_CORNER, panelTop + 1, UiTheme.outline)
        graphics.fill(x, panelTop + 1, x + 1, panelTop + PANEL_CORNER, UiTheme.outline)
    }

    private fun drawPagerTab(graphics: GuiGraphicsExtractor) {
        val left = headerButtons.first { it.action == HeaderAction.PREVIOUS }.x - PAGER_INSET
        val right = bodyRight + PAGER_INSET
        val top = pagerY - PAGER_INSET
        graphics.enableScissor(left, top, right, panelTop)
        try {
            graphics.roundedFill(left, top, right, panelTop + TAB_CORNER, UiTheme.panel, RoundedBoxes.CONTROL_RADIUS)
            graphics.roundedOutline(left, top, right - left, panelTop + TAB_CORNER - top, UiTheme.outline, RoundedBoxes.CONTROL_RADIUS)
        } finally {
            graphics.disableScissor()
        }
    }

    private fun drawTab(graphics: GuiGraphicsExtractor, tab: RecipeButton<RecipeKind>, selected: Boolean, mouseX: Int, mouseY: Int) {
        val top = if (selected) tab.y else tab.y + 3
        val bottom = if (selected) panelTop + 1 else panelTop
        val right = tab.x + tab.width
        val color = when {
            selected -> UiTheme.panel
            tab.contains(mouseX, mouseY) -> UiTheme.hover
            else -> UiTheme.raised
        }
        val roundedBottom = bottom + TAB_CORNER
        graphics.enableScissor(tab.x, top, right, bottom)
        try {
            graphics.roundedFill(tab.x, top, right, roundedBottom, color, RoundedBoxes.CONTROL_RADIUS)
            if (selected) {
                graphics.roundedOutline(tab.x, top, tab.width, roundedBottom - top, UiTheme.outline, RoundedBoxes.CONTROL_RADIUS)
                graphics.fill(tab.x + TAB_CORNER, top, right - TAB_CORNER, top + 1, UiTheme.accent)
            }
        } finally {
            graphics.disableScissor()
        }
        graphics.item(icon(tab.action), tab.x + (tab.width - 16) / 2, top + (bottom - top - 16) / 2)
    }

    private fun drawRecipes(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        if (bodyTop < bodyBottom) {
            graphics.enableScissor(bodyLeft, bodyTop, bodyRight, bodyBottom)
            try {
                for (view in placed) drawView(graphics, view, mouseX, mouseY)
            } finally {
                graphics.disableScissor()
            }
        }
        craftButtonAt(mouseX, mouseY)?.let {
            graphics.setComponentTooltipForNextFrame(font, listOf(Component.literal("/${it.action}")), mouseX, mouseY)
            return
        }
        navButtonAt(mouseX, mouseY)?.let {
            graphics.setComponentTooltipForNextFrame(font, listOf(Component.literal(NavigationLogic.tooltipLabel(it.action))), mouseX, mouseY)
            return
        }
        val slot = recipeSlotAt(mouseX, mouseY) ?: return
        val ingredient = slot.ingredient ?: return
        graphics.setComponentTooltipForNextFrame(font, RepoItemStacks.tooltip(index, ingredient.id, ingredient.count, slot.note) + ItemList.actionHint(), mouseX, mouseY)
    }

    private fun drawView(graphics: GuiGraphicsExtractor, placedView: PlacedView, mouseX: Int, mouseY: Int) {
        val view = placedView.view
        val left = placedView.x
        val top = placedView.y - recipeScroll
        val cardTop = placedView.cardTop - recipeScroll
        graphics.roundedFill(left, cardTop, left + RecipeLayouts.WIDTH, cardTop + placedView.cardHeight, UiTheme.raised)
        view.arrow?.let { drawArrow(graphics, left + it.x, top + it.y) }
        for (text in view.texts) {
            graphics.text(font, text.text, left + text.x, top + text.y, UiTheme.secondary, false)
        }
        for (slot in view.slots) {
            val slotX = left + slot.x
            val slotY = top + slot.y
            graphics.fill(slotX, slotY, slotX + slot.size, slotY + slot.size, UiTheme.outline)
            graphics.fill(slotX + 1, slotY + 1, slotX + slot.size - 1, slotY + slot.size - 1, UiTheme.input)
            val ingredient = slot.ingredient ?: continue
            val stack = RepoItemStacks.stack(index, ingredient.id)
            val inset = (slot.size - ITEM) / 2
            graphics.item(stack, slotX + inset, slotY + inset)
            slot.countLabel?.let { drawCount(graphics, stack, it, slotX + inset, slotY + inset) }
        }
        placedView.cost?.let { drawCost(graphics, it, left, top + RecipeLayouts.INSET) }
        placedView.craft?.let { RecipeButton(it.action, it.x, it.y - recipeScroll, it.width, it.label, it.height).draw(graphics, font, mouseX, mouseY, onCard = true) }
        placedView.nav?.let { RecipeButton(it.action, it.x, it.y - recipeScroll, it.width, it.label, it.height).draw(graphics, font, mouseX, mouseY, onCard = true) }
    }

    private fun drawCost(graphics: GuiGraphicsExtractor, cost: RecipeCost, left: Int, top: Int) {
        val center = left + RecipeLayouts.OUTPUT_X + RecipeLayouts.OUTPUT_SLOT / 2
        fun line(text: String, y: Int, cheaper: Boolean) =
            graphics.text(font, text, center - font.width(text) / 2, y, if (cheaper) HudText.GREEN else UiTheme.secondary, false)
        cost.craft?.let { line("Craft ${formatCoins(it)}", top, cost.craftIsCheaper) }
        cost.buy?.let { line("Buy ${formatCoins(it)}", top + 3 * RecipeLayouts.SLOT - font.lineHeight + 1, cost.buyIsCheaper) }
    }

    private fun drawCount(graphics: GuiGraphicsExtractor, stack: ItemStack, label: String, itemX: Int, itemY: Int) {
        val labelWidth = font.width(label)
        if (labelWidth <= COUNT_WIDTH) return graphics.itemDecorations(font, stack, itemX, itemY, label)
        val scale = COUNT_WIDTH.toFloat() / labelWidth
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(itemX + ITEM + 1f - COUNT_WIDTH, itemY + ITEM + 1f - font.lineHeight * scale)
            pose.scale(scale, scale)
            graphics.text(font, label, 0, 0, COUNT_COLOR, true)
        } finally {
            pose.popMatrix()
        }
    }

    private fun drawArrow(graphics: GuiGraphicsExtractor, left: Int, top: Int) {
        val color = UiTheme.secondary
        graphics.fill(left + 2, top + 8, left + 12, top + 10, color)
        for (step in 0 until 4) graphics.fill(left + 12 + step, top + 5 + step, left + 13 + step, top + 13 - step, color)
    }

    private fun craftButtonAt(mouseX: Int, mouseY: Int): RecipeButton<String>? {
        if (mouseY !in bodyTop until bodyBottom) return null
        return placed.firstNotNullOfOrNull { view -> view.craft?.takeIf { it.contains(mouseX, mouseY + recipeScroll) } }
    }

    private fun navButtonAt(mouseX: Int, mouseY: Int): RecipeButton<NavTarget>? {
        if (mouseY !in bodyTop until bodyBottom) return null
        return placed.firstNotNullOfOrNull { view -> view.nav?.takeIf { it.contains(mouseX, mouseY + recipeScroll) } }
    }

    private fun recipeSlotAt(mouseX: Int, mouseY: Int): RecipeSlot? {
        if (mouseY !in bodyTop until bodyBottom) return null
        return placed.firstNotNullOfOrNull { view -> view.view.slotAt(mouseX - view.x, mouseY - view.y + recipeScroll) }
    }

    private fun navigable(id: String): Boolean = id != NeuIngredient.COINS && index.item(id) != null

    companion object {
        const val PADDING = 6
        const val WIDTH = RecipeLayouts.WIDTH + 2 * PADDING
        private const val TAB_WIDTH = 26
        private const val TAB_HEIGHT = 24
        private const val TAB_CORNER = RoundedBoxes.CONTROL_RADIUS.toInt()
        private const val PANEL_CORNER = RoundedBoxes.PANEL_RADIUS.toInt()
        private const val HEADER_GAP = 4
        private const val TITLE_HEIGHT = 18
        private const val TITLE_GAP = 4
        private const val CARD_INSET = RecipeLayouts.INSET
        private const val CHROME = TAB_HEIGHT + PADDING + TITLE_HEIGHT + TITLE_GAP + RecipeButton.HEIGHT + HEADER_GAP
        private const val HEIGHT = 222
        private const val PAGER_INSET = 3
        private const val BUTTON_X = RecipeLayouts.OUTPUT_X + RecipeLayouts.OUTPUT_SLOT + 4
        private const val ITEM = 16
        private const val COUNT_WIDTH = 17
        private const val COUNT_COLOR = -1
        private const val ICON_SPACE = 20
        private const val LINE = RecipeLayouts.LINE
        private val colorCode = Regex("§([0-9a-fA-F])")
        private const val CRAFT_BUTTON = 12
        private const val GAP = 4

        private val GRID_KINDS = setOf(RecipeKind.CRAFTING, RecipeKind.FORGE, RecipeKind.NPC_SHOP, RecipeKind.TRADE)

        private val icons = HashMap<RecipeKind, ItemStack>()

        private fun icon(kind: RecipeKind): ItemStack = icons.getOrPut(kind) {
            ItemStack(
                when (kind) {
                    RecipeKind.CRAFTING -> Items.CRAFTING_TABLE
                    RecipeKind.FORGE -> Items.BLAST_FURNACE
                    RecipeKind.NPC_SHOP -> Items.EMERALD
                    RecipeKind.TRADE -> Items.GOLD_INGOT
                    RecipeKind.KAT_UPGRADE -> Items.BONE
                    RecipeKind.MOB_DROPS -> Items.IRON_SWORD
                    RecipeKind.ESSENCE -> Items.NETHER_STAR
                    RecipeKind.REFORGE -> Items.ANVIL
                    RecipeKind.INFO -> Items.BOOK
                },
            )
        }
    }
}
