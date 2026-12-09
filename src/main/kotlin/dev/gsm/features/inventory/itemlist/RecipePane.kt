package dev.gsm.features.inventory.itemlist

import dev.gsm.GsmMod
import dev.gsm.core.repo.NeuIngredient
import dev.gsm.core.repo.NeuRecipe
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.inventory.WikiLookup
import dev.gsm.features.inventory.crafthelper.CraftHelper
import dev.gsm.features.general.navigation.NavTarget
import dev.gsm.features.general.navigation.Navigation
import dev.gsm.features.general.navigation.NavigationLogic
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.roundedFill
import dev.gsm.ui.skija.roundedOutline
import dev.gsm.util.ClientFeedback
import dev.gsm.util.OverlayButton
import dev.gsm.ui.skija.UiTheme
import net.minecraft.ChatFormatting
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.network.chat.TextColor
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
        val craft: RecipeButton<String>?,
        val nav: RecipeButton<NavTarget>?,
    )

    private enum class HeaderAction { TREE, PREVIOUS, NEXT, BAZAAR, WIKI, POTION, NAV }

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
    private var bodyTop = 0
    private var recipeScroll
        get() = history.current.recipeScroll
        set(value) { history.current.recipeScroll = value }
    private val wheel = WheelSteps()
    private var bazaarProducts: Map<String, *>? = null
    private var itemLookup: ItemLookup? = null
    private var navTarget: NavTarget? = null
    private var locationLine: String? = null
    private var pageLabel = ""
    private var pageX = 0
    private var titleText = ""
    private var titleColor = UiTheme.text
    private var modeText = ""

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
    private val controlsY: Int get() = titleTop + TITLE_HEIGHT + TITLE_GAP
    private val bodyLeft: Int get() = x + PADDING
    private val bodyRight: Int get() = x + width - PADDING
    private val bodyBottom: Int get() = y + height - PADDING

    fun layout(x: Int, top: Int, maxHeight: Int) {
        this.x = x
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
        val products = GsmMod.prices.currentSnapshot().bazaar
        if (products !== bazaarProducts) {
            updateBazaar(products)
            layoutHeader()
        }
        val selected = history.current.kind
        for (tab in tabs) if (tab.action != selected) drawTab(graphics, tab, false, mouseX, mouseY)
        drawPanel(graphics)
        tabs.firstOrNull { it.action == selected }?.let { drawTab(graphics, it, true, mouseX, mouseY) }
        for (button in headerButtons) button.draw(graphics, font, mouseX, mouseY, enabled = available(button.action))
        graphics.item(RepoItemStacks.stack(index, query.itemId), bodyLeft, titleTop + 1)
        graphics.text(font, titleText, bodyLeft + ICON_SPACE, titleTop, titleColor, false)
        graphics.text(font, modeText, bodyLeft + ICON_SPACE, titleTop + LINE, UiTheme.muted, false)
        val tree = tree
        if (tree == null) {
            graphics.text(font, pageLabel, pageX, controlsY + 3, UiTheme.muted, false)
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
        mouseX in bodyLeft until bodyLeft + ICON_SPACE + font.width(titleText) && mouseY in titleTop until titleTop + TITLE_HEIGHT

    private fun refresh() {
        val entry = history.current
        val query = entry.query
        val recipes = RecipeLookup.find(index, query).let { found ->
            if (query.mode == RecipeMode.USAGES) RecipeLookup.withoutHiddenOutputs(found, AlphaItems.hiddenOnThisServer(index)) else found
        }
        kinds = RecipeLookup.kinds(recipes)
        val kind = entry.kind?.takeIf { it in kinds } ?: kinds.firstOrNull()
        entry.kind = kind
        views = RecipeLookup.ofKind(recipes, kind).map(::layoutView)
        treeAvailable = query.mode == RecipeMode.RECIPES && CraftHelper.enabled && CraftHelper.canTrack(index, query.itemId)
        tree = if (treeAvailable && entry.treeMode) CraftTreePane(index, font, entry) else null
        val item = index.item(query.itemId)
        navTarget = item?.let(NavigationLogic::targetForItem)
        locationLine = item?.location?.let { "Location: ${NavigationLogic.locationSummary(it)}" }
        updateBazaar(GsmMod.prices.currentSnapshot().bazaar)
        wheel.clear()
        val chrome = TAB_HEIGHT + PADDING + TITLE_HEIGHT + TITLE_GAP + RecipeButton.HEIGHT + HEADER_GAP
        pages = RecipeLayouts.pages(views.map { it.height }, maxHeight - chrome - PADDING, GAP)
        val tallestPage = pages.maxOfOrNull { page -> page.sumOf { views[it].height } + GAP * (page.count() - 1) }
            ?: emptyHeight()
        height = if (tree == null) minOf(maxHeight, chrome + tallestPage + PADDING) else maxHeight
        y = areaTop + (maxHeight - height) / 2
        bodyTop = y + chrome
        val tabWidth = if (kinds.isEmpty()) TAB_WIDTH else minOf(TAB_WIDTH, width / kinds.size)
        tabs = if (tree == null) kinds.mapIndexed { i, tabKind ->
            RecipeButton(tabKind, x + i * tabWidth, y, tabWidth, tabKind.label, TAB_HEIGHT)
        } else emptyList()
        tree?.layout(bodyLeft, bodyTop, bodyRight, bodyBottom)
        entry.page = entry.page.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        showPage()
    }

    private fun layoutView(recipe: NeuRecipe): RecipeView {
        val view = RecipeLayouts.layout(recipe, { index.item(it)?.craftRequirements.orEmpty() }) { RepoItemStacks.displayName(index, it) }
        if (view.kind == RecipeKind.INFO || view.kind == RecipeKind.REFORGE) {
            return RecipeLayouts.wrapDetails(view) { text ->
                font.splitter.splitLines(text, RecipeLayouts.WIDTH - 2 * PADDING, Style.EMPTY).map { it.string }
            }
        }
        return view.copy(texts = view.texts.map { it.copy(text = font.plainSubstrByWidth(it.text, RecipeLayouts.WIDTH - it.x - PADDING)) })
    }

    private fun showPage() {
        var top = bodyTop
        placed = pages.getOrNull(history.current.page)
            ?.map { i -> placeView(views[i], bodyLeft, top).also { top += views[i].height + GAP } }
            .orEmpty()
        if (tree == null) recipeScroll = recipeScroll.coerceIn(0, (top - GAP - bodyBottom).coerceAtLeast(0))
        layoutHeader()
    }

    private fun placeView(view: RecipeView, left: Int, top: Int): PlacedView {
        val recipe = view.recipe as? NeuRecipe.Crafting
        val output = view.slots.firstOrNull { it.x == RecipeLayouts.OUTPUT_X }
        val commandId = recipe?.takeIf { GsmMod.skyBlock.inSkyBlock }?.output?.id?.let(index::item)?.let(ViewRecipeCommand::command)
        val craft = if (commandId != null && output != null) {
            RecipeButton(commandId, left + RecipeLayouts.OUTPUT_X + RecipeLayouts.SLOT + 4, top + output.y + 3, CRAFT_BUTTON, "+", CRAFT_BUTTON)
        } else null
        val navTarget = if (craft == null && output != null && Navigation.enabled && GsmMod.skyBlock.inSkyBlock) {
            NavigationLogic.targetForRecipe(index, view.recipe)
        } else null
        val nav = if (navTarget != null && output != null) {
            val navX = left + RecipeLayouts.OUTPUT_X + RecipeLayouts.SLOT + 4
            val maxWidth = (left + RecipeLayouts.WIDTH - navX - 2).coerceAtLeast(CRAFT_BUTTON)
            val navWidth = minOf(font.width("Nav") + 6, maxWidth)
            RecipeButton(navTarget, navX, top + output.y + 3, navWidth, "Nav", CRAFT_BUTTON)
        } else null
        return PlacedView(view, left, top, craft, nav)
    }

    private fun layoutHeader() {
        val entry = history.current
        val buttons = ArrayList<RecipeButton<HeaderAction>>()
        var edge = bodyLeft
        fun add(action: HeaderAction, label: String, y: Int = controlsY) {
            val width = maxOf(RecipeButton.HEIGHT, font.width(label) + 6)
            buttons += RecipeButton(action, edge, y, width, label)
            edge += width + 2
        }
        titleText = fit(RepoItemStacks.displayName(index, entry.query.itemId), bodyRight - bodyLeft - ICON_SPACE)
        titleColor = index.item(entry.query.itemId)?.displayName?.let(::legacyColor) ?: UiTheme.text
        modeText = entry.query.mode.label.replaceFirstChar(Char::uppercaseChar)
        if (treeAvailable) add(HeaderAction.TREE, if (tree == null) "Tree" else "Recipes")
        if (navTarget != null && Navigation.enabled && GsmMod.skyBlock.inSkyBlock) add(HeaderAction.NAV, "Nav")
        if (itemLookup != null) add(HeaderAction.WIKI, "Wiki")
        if (itemLookup?.bazaarProduct != null && GsmMod.skyBlock.inSkyBlock) add(HeaderAction.BAZAAR, "BZ")
        if (query.mode == RecipeMode.RECIPES && GsmMod.skyBlock.inSkyBlock && index.item(query.itemId)?.let(ViewRecipeCommand::potion) != null) {
            add(HeaderAction.POTION, "+")
        }
        pageLabel = if (tree == null && pages.size > 1) "${entry.page + 1}/${pages.size}" else ""
        if (pageLabel.isNotEmpty()) {
            val arrowWidth = RecipeButton.HEIGHT
            pageX = bodyRight - arrowWidth - 2 - font.width(pageLabel)
            buttons += RecipeButton(HeaderAction.PREVIOUS, pageX - 2 - arrowWidth, controlsY, arrowWidth, "<")
            buttons += RecipeButton(HeaderAction.NEXT, bodyRight - arrowWidth, controlsY, arrowWidth, ">")
        }
        headerButtons = buttons
    }

    private fun fit(text: String, width: Int): String {
        if (font.width(text) <= width) return text
        return font.plainSubstrByWidth(text, (width - font.width(ELLIPSIS)).coerceAtLeast(0)).trimEnd() + ELLIPSIS
    }

    private fun legacyColor(formatted: String): Int? {
        val code = colorCode.find(formatted)?.groupValues?.get(1)?.single() ?: return null
        return ChatFormatting.getByCode(code)?.let(TextColor::fromLegacyFormat)?.let { 0xFF000000.toInt() or it.value }
    }

    private fun emptyLines(): List<Pair<String, Int>> {
        locationLine?.let { return listOf(it to UiTheme.secondary) }
        if (query.mode == RecipeMode.USAGES) return listOf("Not used in any recipe" to UiTheme.secondary)
        return listOf("No known recipe" to UiTheme.secondary, "check the wiki for how to get it" to UiTheme.muted)
    }

    private fun emptyHeight(): Int = 2 * CARD_INSET + emptyLines().size * LINE - 1

    private fun drawEmpty(graphics: GuiGraphicsExtractor) {
        graphics.roundedFill(bodyLeft, bodyTop, bodyRight, bodyTop + emptyHeight(), UiTheme.raised)
        emptyLines().forEachIndexed { i, (text, color) ->
            graphics.text(font, fit(text, bodyRight - bodyLeft - 2 * CARD_INSET), bodyLeft + CARD_INSET, bodyTop + CARD_INSET + i * LINE, color, false)
        }
    }

    private fun updateBazaar(products: Map<String, *>) {
        bazaarProducts = products
        itemLookup = index.item(query.itemId)?.let { ItemLookup.from(it, products) }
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
            HeaderAction.BAZAAR -> {
                val lookup = itemLookup ?: return
                if (lookup.bazaarProduct in GsmMod.prices.currentSnapshot().bazaar) ClientFeedback.sendServerCommand(lookup.marketCommand)
            }
            HeaderAction.TREE -> {
                history.current.treeMode = tree == null
                refresh()
            }
            HeaderAction.PREVIOUS -> turnPage(-1)
            HeaderAction.NEXT -> turnPage(1)
            HeaderAction.NAV -> Unit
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
        graphics.roundedFill(left, top, left + RecipeLayouts.WIDTH, top + view.height, UiTheme.raised)
        graphics.text(font, view.kind.label, left + 4, top + 2, UiTheme.muted, false)
        view.arrow?.let { drawArrow(graphics, left + it.x, top + it.y) }
        for (text in view.texts) {
            graphics.text(font, text.text, left + text.x, top + text.y, UiTheme.secondary, false)
        }
        for (slot in view.slots) {
            val slotX = left + slot.x
            val slotY = top + slot.y
            graphics.fill(slotX, slotY, slotX + RecipeLayouts.SLOT, slotY + RecipeLayouts.SLOT, UiTheme.input)
            val ingredient = slot.ingredient ?: continue
            val stack = RepoItemStacks.stack(index, ingredient.id)
            graphics.item(stack, slotX + 1, slotY + 1)
            slot.countLabel?.let { graphics.itemDecorations(font, stack, slotX + 1, slotY + 1, it) }
        }
        placedView.craft?.let { RecipeButton(it.action, it.x, it.y - recipeScroll, it.width, it.label, it.height).draw(graphics, font, mouseX, mouseY) }
        placedView.nav?.let { RecipeButton(it.action, it.x, it.y - recipeScroll, it.width, it.label, it.height).draw(graphics, font, mouseX, mouseY) }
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
        private const val CARD_INSET = 4
        private const val ICON_SPACE = 20
        private const val LINE = RecipeLayouts.LINE
        private const val ELLIPSIS = "…"
        private val colorCode = Regex("§([0-9a-fA-F])")
        private const val CRAFT_BUTTON = 12
        private const val GAP = 6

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
