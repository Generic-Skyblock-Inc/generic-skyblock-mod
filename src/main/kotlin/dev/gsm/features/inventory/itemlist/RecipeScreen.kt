package dev.gsm.features.inventory.itemlist

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.repo.NeuItem
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.features.general.navigation.Navigation
import dev.gsm.features.inventory.ContainerSearch
import dev.gsm.features.inventory.ContainerSearchBar
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.InputUtil
import kotlin.math.ceil
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component

internal class RecipeButton<T>(val action: T, val x: Int, val y: Int, val width: Int, val label: String, val height: Int = HEIGHT) {
    fun contains(mouseX: Int, mouseY: Int): Boolean = mouseX in x until x + width && mouseY in y until y + height

    fun draw(graphics: GuiGraphicsExtractor, font: Font, mouseX: Int, mouseY: Int, selected: Boolean = false, enabled: Boolean = true, onCard: Boolean = false) {
        val hovered = enabled && contains(mouseX, mouseY)
        val background = when {
            selected -> UiTheme.selected
            hovered -> if (onCard) UiTheme.pressed else UiTheme.hover
            else -> if (onCard) UiTheme.selected else UiTheme.raised
        }
        graphics.roundedFill(x, y, x + width, y + height, background, RoundedBoxes.CONTROL_RADIUS)
        if (selected) graphics.fill(x + UNDERLINE_INSET, y + height - 1, x + width - UNDERLINE_INSET, y + height, UiTheme.accent)
        val textY = y + (height - font.lineHeight + 1) / 2
        graphics.text(font, label, x + (width - font.width(label)) / 2, textY, if (!enabled) UiTheme.muted else if (selected || hovered) UiTheme.text else UiTheme.secondary, false)
    }

    companion object {
        const val HEIGHT = 14
        const val UNDERLINE_INSET = RoundedBoxes.CONTROL_RADIUS.toInt()
    }
}

internal fun Font.fit(text: String, width: Int): String {
    if (width(text) <= width) return text
    return plainSubstrByWidth(text, (width - width(ELLIPSIS)).coerceAtLeast(0)).trimEnd() + ELLIPSIS
}

private const val ELLIPSIS = "…"

internal class RecipeScreen(
    private val index: NeuRepoIndex,
    private val initial: RecipeQuery,
    private val parent: Screen?,
) : Screen(Component.literal("Recipes")) {
    private var pane: RecipePane? = null

    override fun init() {
        if (!ItemList.enabled) return
        val centered = ((width - RecipePane.WIDTH) / 2).coerceAtLeast(MARGIN)
        val spaceForList = ItemListLogic.GAP + ItemListLogic.MARGIN + 2 * ItemListLogic.PADDING + ItemListLogic.MIN_COLUMNS * ItemListLogic.CELL
        val withSidebar = width - RecipePane.WIDTH - spaceForList
        val x = if (ItemList.showsList && withSidebar >= MARGIN) minOf(centered, withSidebar) else centered
        val bar = if (ItemList.showsList) ContainerSearch.recipeBarRect(this) else null
        val top = if (bar != null && bar.y <= height / 2f) maxOf(MARGIN, ceil(bar.bottom).toInt() + MARGIN) else MARGIN
        val bottom = if (bar != null && bar.y > height / 2f) minOf(height - MARGIN, bar.y.toInt() - MARGIN) else height - MARGIN
        val current = pane ?: RecipePane(index, initial, font).also { pane = it }
        current.layout(x, top, (bottom - top).coerceAtLeast(80), height)
    }

    override fun isPauseScreen(): Boolean = false

    override fun onClose() {
        val origin = parent.takeUnless { it is AbstractContainerScreen<*> && minecraft.player?.containerMenu !== it.menu }
        minecraft.gui.setScreen(origin)
    }

    override fun removed() {
        ItemList.hidePanel()
        super.removed()
    }

    fun itemAt(x: Int, y: Int): NeuItem? {
        if (!ItemList.enabled) return null
        val id = if (ItemList.showsList && ItemList.panel.contains(x, y)) ItemList.panel.itemAt(x, y) else pane?.hoveredItem(x, y)
        return id?.let(index::item)
    }

    private fun navigate(query: RecipeQuery) {
        val current = pane ?: return
        ItemList.openRecipes(query, this) { _, it -> current.navigate(it) }
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        if (!ItemList.enabled) {
            onClose()
            return
        }
        super.extractRenderState(graphics, mouseX, mouseY, a)
        val current = pane ?: return
        current.render(graphics, mouseX, mouseY)
        if (ItemList.showsList) {
            val paneBounds = ContainerPanelBounds(current.x, current.y, current.width, current.height)
            val barBounds = ContainerSearch.recipeBarRect(this, listOf(paneBounds))?.let(ContainerSearchBar::bounds)
            ItemList.panel.render(graphics, width, height, current.x + current.width, mouseX, mouseY, index, listOfNotNull(barBounds))
            val matches = if (ContainerSearch.query.isBlank()) null else ItemList.panel.matchCount
            ContainerSearch.drawOverRecipe(this, graphics, listOf(paneBounds), matches)
        } else {
            ItemList.hidePanel()
        }
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (!ItemList.enabled) return false
        InputUtil.mouseKey(event.buttonInfo())?.let { if (!ContainerSearch.capturesInput() && pressItemKey(it)) return true }
        when (event.button()) {
            InputConstants.MOUSE_BUTTON_4 -> return true.also { pane?.back() }
            InputConstants.MOUSE_BUTTON_5 -> return true.also { pane?.forward() }
        }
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
        return when (val result = pane?.click(x, y, button) ?: PaneClick.Ignored) {
            PaneClick.Ignored -> super.mouseClicked(event, doubleClick)
            PaneClick.Handled -> true
            is PaneClick.Open -> {
                navigate(result.query)
                true
            }
            is PaneClick.Craft -> {
                ClientFeedback.sendServerCommand(result.command)
                true
            }
            is PaneClick.Navigate -> {
                if (Navigation.navigateToTarget(result.target)) minecraft.gui.setScreen(null)
                true
            }
        }
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean =
        (event.button() == InputConstants.MOUSE_BUTTON_LEFT && ItemList.showsList && ItemList.panel.drag(event.x().toInt())) || super.mouseDragged(event, dx, dy)

    override fun mouseReleased(event: MouseButtonEvent): Boolean =
        (event.button() == InputConstants.MOUSE_BUTTON_LEFT && ItemList.showsList && ItemList.panel.release()) || super.mouseReleased(event)

    override fun mouseScrolled(mouseX: Double, mouseY: Double, scrollX: Double, scrollY: Double): Boolean {
        if (!ItemList.enabled) return false
        val x = mouseX.toInt()
        val y = mouseY.toInt()
        if (ItemList.showsList && ItemList.panel.scroll(x, y, scrollY)) return true
        if (pane?.scroll(x, y, scrollY) == true) return true
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (!ItemList.enabled) return false
        if (ContainerSearch.capturesInput()) return true
        val listShown = ItemList.showsList
        if (listShown) {
            val search = KeyPressEvent(event)
            ItemList.panel.search.handleKey(search, "")
            if (search.consumed) return true
            if (event.isEscape && ItemList.panel.closeMenus()) return true
        }
        if (minecraft.options.keyInventory.matches(event)) {
            onClose()
            return true
        }
        if (pressItemKey(event)) return true
        val current = pane ?: return super.keyPressed(event)
        when (event.key()) {
            InputConstants.KEY_BACKSPACE -> current.back()
            InputConstants.KEY_LEFT -> current.turnPage(-1)
            InputConstants.KEY_RIGHT -> current.turnPage(1)
            else -> return super.keyPressed(event)
        }
        return true
    }

    private fun pressItemKey(event: KeyEvent): Boolean {
        val listShown = ItemList.showsList
        if (!ItemList.handleKey(event, listShown, hoveredItem = { x, y -> pane?.hoveredItem(x, y) }, open = ::navigate)) return false
        if (listShown != ItemList.showsList) init()
        return true
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (ContainerSearch.capturesInput()) return true
        if (!ItemList.showsList || !ItemList.panel.search.active) return super.charTyped(event)
        if (event.isAllowedChatCharacter) ItemList.panel.type(event.codepointAsString())
        return true
    }

    private companion object {
        const val MARGIN = 8
    }
}
