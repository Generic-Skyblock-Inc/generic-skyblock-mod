package dev.gsm.features.inventory

import dev.gsm.util.ContainerOverlays
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.chestSlots
import dev.gsm.util.stripFormatting
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.Items
import kotlin.math.ceil

internal enum class WardrobeSlotState { EQUIPPED, READY, EMPTY, LOCKED }

internal enum class WardrobeButtonItem { RED_DYE, GRAY_DYE, OTHER }

internal data class WardrobePage(val current: Int, val total: Int)

internal enum class WardrobeExit(val label: String) { GO_BACK("Go Back"), CLOSE("Close") }

internal enum class WardrobeStyle { MODEL, ICONS }

internal data class WardrobeHeader(val titleWidth: Int, val pageWidth: Int, val exitWidths: List<Int>)

internal data class WardrobeCard(
    val index: Int, val bounds: ContainerPanelBounds, val body: ContainerPanelBounds, val pieces: List<ContainerPanelBounds>,
)

internal data class WardrobeLayout(
    val panel: ContainerPanelBounds,
    val title: ContainerPanelBounds,
    val previous: ContainerPanelBounds,
    val page: ContainerPanelBounds,
    val next: ContainerPanelBounds,
    val exits: List<ContainerPanelBounds>,
    val cards: List<WardrobeCard>,
)

internal class WardrobeMemory<K, T> {
    private val seen = HashMap<K, List<T?>>()

    fun update(key: K, live: List<T?>, replace: Boolean = false): List<T?> {
        val before = if (replace) null else seen[key]
        return live.mapIndexed { index, value -> value ?: before?.getOrNull(index) }.also { seen[key] = it }
    }

    fun clear() = seen.clear()
}

internal object CustomWardrobeLogic {
    const val SLOTS_PER_PAGE = 9
    const val PIECES = 4
    const val CARD_LABEL = 14
    const val BUTTON_SIZE = 16
    const val BUTTON_PADDING = 6
    const val SMALL_ICON = 16
    private const val LARGE_ICON = 32
    private const val ICON_GAP = 2
    private const val ICON_CARD_SPACE = 24
    private const val CARD_GAP = 4
    private const val CARD_INSET = 2
    private const val PANEL_PADDING = 8
    private const val HEADER_GAP = 8
    private const val MAX_ROWS = 3
    private const val MAX_MODEL_HEIGHT = 170
    private const val MODEL_RATIO = 1.85f
    private const val FEWER_ROWS_SHARE = .8f
    private val bodyShares = listOf(.28f, .34f, .2f, .18f)
    private val exitSlots = WardrobeLogic.PREVIOUS_PAGE_SLOT + 1 until WardrobeLogic.NEXT_PAGE_SLOT
    private val pagePattern = Regex("""^\((\d+)/(\d+)\) """)

    fun buttonSlot(index: Int): Int = WardrobeMenu.ARMOR.equipSlots[index]

    fun pieceSlots(index: Int): List<Int> = (0 until PIECES).map { piece -> piece * SLOTS_PER_PAGE + index }

    fun page(title: String): WardrobePage {
        val match = pagePattern.find(title) ?: return WardrobePage(1, 1)
        val (current, total) = match.destructured
        return WardrobePage(current.toInt(), total.toInt().coerceAtLeast(1))
    }

    fun slotNumber(page: WardrobePage, index: Int): Int = (page.current - 1) * SLOTS_PER_PAGE + index + 1

    fun state(screen: AbstractContainerScreen<*>, slot: Int): WardrobeSlotState {
        val button = screen.chestSlots().getOrNull(slot)?.takeIf { it.isActive && it.hasItem() }?.item ?: return WardrobeSlotState.EMPTY
        val item = when {
            button.`is`(Items.DYE.red()) -> WardrobeButtonItem.RED_DYE
            button.`is`(Items.DYE.gray()) -> WardrobeButtonItem.GRAY_DYE
            else -> WardrobeButtonItem.OTHER
        }
        return state(stripFormatting(button.hoverName.string).trim(), item)
    }

    fun isPageButton(screen: AbstractContainerScreen<*>, slot: Int): Boolean {
        val button = screen.chestSlots().getOrNull(slot)?.takeIf { it.isActive }?.item ?: return false
        return isPageButton(slot, button.`is`(Items.ARROW), stripFormatting(button.hoverName.string).trim())
    }

    fun isPageButton(slot: Int, arrow: Boolean, name: String): Boolean {
        val direction = when (slot) {
            WardrobeLogic.PREVIOUS_PAGE_SLOT -> PageDirection.BACKWARD
            WardrobeLogic.NEXT_PAGE_SLOT -> PageDirection.FORWARD
            else -> return false
        }
        return arrow && PageButtons.matches(name, direction)
    }

    fun state(buttonName: String, item: WardrobeButtonItem): WardrobeSlotState = when {
        item == WardrobeButtonItem.RED_DYE || buttonName.contains("Locked") -> WardrobeSlotState.LOCKED
        item == WardrobeButtonItem.GRAY_DYE || buttonName.contains("Empty") -> WardrobeSlotState.EMPTY
        WardrobeLogic.isEquippedButton(buttonName) -> WardrobeSlotState.EQUIPPED
        readyButton.matches(buttonName) -> WardrobeSlotState.READY
        else -> WardrobeSlotState.EMPTY
    }

    private val readyButton = Regex("""Slot \d+: Ready""")

    fun clickable(state: WardrobeSlotState): Boolean = state == WardrobeSlotState.EQUIPPED || state == WardrobeSlotState.READY

    fun exitSlot(exit: WardrobeExit, name: (Int) -> String?): Int? = exitSlots.firstOrNull { name(it) == exit.label }

    fun layout(screenWidth: Int, screenHeight: Int, style: WardrobeStyle, header: WardrobeHeader): WardrobeLayout {
        val outside = 2 * (ContainerOverlays.MARGIN + PANEL_PADDING)
        val room = CardRoom(screenWidth - outside, screenHeight - outside - BUTTON_SIZE - HEADER_GAP)
        val grid = if (style == WardrobeStyle.MODEL) modelGrid(room) else iconGrid(room)
        val gridWidth = grid.columns * (grid.width + CARD_GAP) - CARD_GAP
        val gridHeight = grid.rows * (grid.height + CARD_GAP) - CARD_GAP
        val pagerWidth = header.pageWidth + 2 * (BUTTON_SIZE + CARD_GAP)
        val exitsWidth = header.exitWidths.sumOf { it + CARD_GAP }
        val contentWidth = maxOf(gridWidth, header.titleWidth + pagerWidth + exitsWidth + 2 * HEADER_GAP)
        val panelWidth = contentWidth + 2 * PANEL_PADDING
        val panelHeight = BUTTON_SIZE + HEADER_GAP + gridHeight + 2 * PANEL_PADDING
        val panel = ContainerPanelBounds((screenWidth - panelWidth) / 2, (screenHeight - panelHeight) / 2, panelWidth, panelHeight)
        val left = panel.x + PANEL_PADDING
        val right = left + contentWidth
        val top = panel.y + PANEL_PADDING

        val pagerLeft = ((screenWidth - pagerWidth) / 2)
            .coerceAtMost(right - exitsWidth - HEADER_GAP - pagerWidth).coerceAtLeast(left + header.titleWidth + HEADER_GAP)
        var exitX = right - exitsWidth + CARD_GAP
        val exits = header.exitWidths.map { width ->
            ContainerPanelBounds(exitX, top, width, BUTTON_SIZE).also { exitX += width + CARD_GAP }
        }

        val gridTop = top + BUTTON_SIZE + HEADER_GAP
        val cards = (0 until SLOTS_PER_PAGE).map { index ->
            val row = index / grid.columns
            val inRow = minOf(grid.columns, SLOTS_PER_PAGE - row * grid.columns)
            val rowLeft = (screenWidth - inRow * (grid.width + CARD_GAP) + CARD_GAP) / 2
            val bounds = ContainerPanelBounds(
                rowLeft + index % grid.columns * (grid.width + CARD_GAP), gridTop + row * (grid.height + CARD_GAP), grid.width, grid.height,
            )
            val body = ContainerPanelBounds(
                bounds.x + CARD_INSET, bounds.y + CARD_LABEL, bounds.width - 2 * CARD_INSET, bounds.height - CARD_LABEL - CARD_INSET,
            )
            WardrobeCard(index, bounds, body, if (style == WardrobeStyle.MODEL) bodyParts(body) else iconBoxes(body, grid.icon))
        }
        return WardrobeLayout(
            panel,
            ContainerPanelBounds(left, top, header.titleWidth, BUTTON_SIZE),
            ContainerPanelBounds(pagerLeft, top, BUTTON_SIZE, BUTTON_SIZE),
            ContainerPanelBounds(pagerLeft + BUTTON_SIZE + CARD_GAP, top, header.pageWidth, BUTTON_SIZE),
            ContainerPanelBounds(pagerLeft + pagerWidth - BUTTON_SIZE, top, BUTTON_SIZE, BUTTON_SIZE),
            exits, cards,
        )
    }

    private class CardRoom(val width: Int, val height: Int) {
        fun cardWidth(columns: Int): Int = (width - (columns - 1) * CARD_GAP) / columns
        fun cardHeight(rows: Int): Int = (height - (rows - 1) * CARD_GAP) / rows
    }

    private class CardGrid(val columns: Int, val width: Int, val height: Int, val icon: Int = 0) {
        val rows = (SLOTS_PER_PAGE + columns - 1) / columns
    }

    private fun columnsFor(rows: Int): Int = (SLOTS_PER_PAGE + rows - 1) / rows

    private fun modelGrid(room: CardRoom): CardGrid {
        val heights = (1..MAX_ROWS).associateWith { rows ->
            val wide = (room.cardWidth(columnsFor(rows)) - 2 * CARD_INSET) * MODEL_RATIO
            minOf(wide.toInt(), room.cardHeight(rows) - CARD_LABEL - CARD_INSET, MAX_MODEL_HEIGHT)
        }
        val rows = heights.keys.first { heights.getValue(it) >= heights.values.max() * FEWER_ROWS_SHARE }
        val height = heights.getValue(rows)
        val width = minOf(ceil(height / MODEL_RATIO).toInt() + 2 * CARD_INSET, room.cardWidth(columnsFor(rows)))
        return CardGrid(columnsFor(rows), width, height + CARD_LABEL + CARD_INSET)
    }

    private fun iconGrid(room: CardRoom): CardGrid {
        fun height(icon: Int) = CARD_LABEL + PIECES * (icon + ICON_GAP) + ICON_GAP + CARD_INSET
        val widest = room.cardWidth(SLOTS_PER_PAGE)
        val icon = if (widest >= LARGE_ICON + 2 * CARD_INSET && room.height >= height(LARGE_ICON)) LARGE_ICON else SMALL_ICON
        return CardGrid(SLOTS_PER_PAGE, minOf(widest, icon + ICON_CARD_SPACE), height(icon), icon)
    }

    private fun bodyParts(body: ContainerPanelBounds): List<ContainerPanelBounds> {
        var top = body.y
        return bodyShares.mapIndexed { index, share ->
            val bottom = if (index == bodyShares.lastIndex) body.y + body.height else top + (body.height * share).toInt()
            ContainerPanelBounds(body.x, top, body.width, bottom - top).also { top = bottom }
        }
    }

    private fun iconBoxes(body: ContainerPanelBounds, icon: Int): List<ContainerPanelBounds> = List(PIECES) { index ->
        ContainerPanelBounds(body.x + (body.width - icon) / 2, body.y + ICON_GAP + index * (icon + ICON_GAP), icon, icon)
    }
}
