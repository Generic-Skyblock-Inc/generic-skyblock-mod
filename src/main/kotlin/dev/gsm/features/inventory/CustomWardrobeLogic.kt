package dev.gsm.features.inventory

import dev.gsm.util.chestSlots
import dev.gsm.util.stripFormatting
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.Items

internal enum class WardrobeSlotState { EQUIPPED, READY, EMPTY, LOCKED }

internal enum class WardrobeButtonItem { RED_DYE, GRAY_DYE, OTHER }

internal data class WardrobePage(val current: Int, val total: Int)

internal data class WardrobeCard(val index: Int, val x: Int, val y: Int, val width: Int, val height: Int) {
    fun contains(px: Int, py: Int): Boolean = px in x until x + width && py in y until y + height
}

internal object CustomWardrobeLogic {
    const val SLOTS_PER_PAGE = 9
    const val PIECES = 4
    const val CARD_WIDTH = 40
    const val CARD_GAP = 4
    const val CARD_HEADER = 12
    const val PIECE_SIZE = 18
    const val CARD_HEIGHT = CARD_HEADER + PIECES * PIECE_SIZE + 4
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

    fun layout(screenWidth: Int, top: Int): List<WardrobeCard> {
        val columns = ((screenWidth - CARD_GAP) / (CARD_WIDTH + CARD_GAP)).coerceIn(1, SLOTS_PER_PAGE)
        val gridWidth = columns * (CARD_WIDTH + CARD_GAP) - CARD_GAP
        val left = (screenWidth - gridWidth) / 2
        return (0 until SLOTS_PER_PAGE).map { index ->
            val column = index % columns
            val row = index / columns
            WardrobeCard(index, left + column * (CARD_WIDTH + CARD_GAP), top + row * (CARD_HEIGHT + CARD_GAP), CARD_WIDTH, CARD_HEIGHT)
        }
    }
}
