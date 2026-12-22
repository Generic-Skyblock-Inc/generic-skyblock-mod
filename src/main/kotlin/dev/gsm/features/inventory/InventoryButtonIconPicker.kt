package dev.gsm.features.inventory

import dev.gsm.core.repo.NeuRepo
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.ContainerPanelBounds
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.network.chat.Component
import kotlin.math.roundToInt

internal class InventoryButtonIconPicker(private val pick: (String) -> Unit) {
    private val font = Minecraft.getInstance().font
    val search = EditBox(font, 0, 0, COLUMNS * CELL - 2 * FIELD_INSET, font.lineHeight, Component.literal("Search Icons")).apply {
        setBordered(false)
        setHint(Component.literal("search items").withColor(UiTheme.muted))
        setMaxLength(InventoryButtonsLogic.MAX_ICON_LENGTH)
    }
    private var source: List<IconChoice> = emptyList()
    private var query = ""
    private var shown: List<IconChoice> = emptyList()
    private var scroll = 0
    private val grab = StorageLayout.ScrollbarGrab()
    private var bounds = ContainerPanelBounds(0, 0, 0, 0)
    private val gridX get() = bounds.x + PADDING
    private val gridY get() = bounds.y + PADDING + FIELD_HEIGHT + PADDING
    private val scrollbar: StorageLayout.Scrollbar?
        get() {
            val content = (shown.size + COLUMNS - 1) / COLUMNS * CELL
            return if (content <= GRID_HEIGHT) null else StorageLayout.Scrollbar(gridX + COLUMNS * CELL + 2, gridY, GRID_HEIGHT, content)
        }

    fun layout(screenWidth: Int, screenHeight: Int) {
        bounds = ContainerPanelBounds((screenWidth - WIDTH) / 2, (screenHeight - HEIGHT) / 2, WIDTH, HEIGHT)
        search.setX(gridX + FIELD_INSET)
        search.setY(bounds.y + PADDING + FIELD_INSET)
    }

    fun draw(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) {
        refresh()
        val (x, y, width, height) = bounds
        graphics.nextStratum()
        RoundedBoxes.outlined(graphics, x, y, x + width, y + height, UiTheme.panel, UiTheme.outline)
        RoundedBoxes.outlined(graphics, gridX, y + PADDING, gridX + COLUMNS * CELL, y + PADDING + FIELD_HEIGHT, UiTheme.input,
            if (search.isFocused) UiTheme.accent else UiTheme.outline, RoundedBoxes.CONTROL_RADIUS)
        search.extractRenderState(graphics, mouseX, mouseY, delta)
        val hovered = indexAt(mouseX, mouseY)
        graphics.enableScissor(gridX, gridY, gridX + COLUMNS * CELL, gridY + GRID_HEIGHT)
        for (index in scroll / CELL * COLUMNS until minOf(shown.size, ((scroll + GRID_HEIGHT) / CELL + 1) * COLUMNS)) {
            val cellX = gridX + index % COLUMNS * CELL
            val cellY = gridY + index / COLUMNS * CELL - scroll
            if (index == hovered) graphics.roundedFill(cellX, cellY, cellX + CELL, cellY + CELL, UiTheme.hover, RoundedBoxes.CONTROL_RADIUS)
            graphics.item(InventoryButtonIcons.stack(shown[index].icon), cellX + 1, cellY + 1)
        }
        graphics.disableScissor()
        scrollbar?.let { StorageOverlay.drawScrollbar(graphics, it, scroll) }
        val status = when {
            hovered != null -> shown[hovered].name
            shown.isEmpty() -> "no items found"
            NeuRepo.index == null -> "skyblock items are still loading"
            else -> "${shown.size} items"
        }
        graphics.text(font, font.plainSubstrByWidth(status, COLUMNS * CELL), gridX, gridY + GRID_HEIGHT + PADDING,
            if (hovered != null) UiTheme.text else UiTheme.muted, false)
    }

    fun contains(x: Int, y: Int): Boolean = bounds.contains(x, y)

    fun overSearch(x: Int, y: Int): Boolean = x in gridX until gridX + COLUMNS * CELL && y in bounds.y + PADDING until bounds.y + PADDING + FIELD_HEIGHT

    fun click(x: Int, y: Int) {
        val bar = scrollbar
        if (bar != null && bar.contains(x, y)) {
            scroll = grab.press(bar, y, scroll)
            return
        }
        indexAt(x, y)?.let { pick(shown[it].icon) }
    }

    fun pickFirst() {
        shown.firstOrNull()?.let { pick(it.icon) }
    }

    fun drag(y: Int) {
        grab.drag(scrollbar, y)?.let { scroll = it }
    }

    fun release() = grab.release()

    fun scroll(amount: Double) {
        val limit = scrollbar?.maxScroll ?: 0
        scroll = (scroll - (amount * CELL * 2).roundToInt()).coerceIn(0, limit)
    }

    private fun refresh() {
        val choices = InventoryButtonIcons.choices()
        if (choices === source && search.value == query) return
        if (search.value != query) scroll = 0
        source = choices
        query = search.value
        shown = InventoryButtonIcons.search(choices, query)
        scroll = scroll.coerceIn(0, scrollbar?.maxScroll ?: 0)
    }

    private fun indexAt(x: Int, y: Int): Int? {
        if (x !in gridX until gridX + COLUMNS * CELL || y !in gridY until gridY + GRID_HEIGHT) return null
        return ((y - gridY + scroll) / CELL * COLUMNS + (x - gridX) / CELL).takeIf { it in shown.indices }
    }

    private companion object {
        const val CELL = 18
        const val COLUMNS = 12
        const val PADDING = 6
        const val FIELD_HEIGHT = 16
        const val FIELD_INSET = 4
        const val GRID_HEIGHT = 7 * CELL
        const val WIDTH = COLUMNS * CELL + 2 * PADDING + 4
        const val HEIGHT = FIELD_HEIGHT + GRID_HEIGHT + 9 + 4 * PADDING
    }
}
