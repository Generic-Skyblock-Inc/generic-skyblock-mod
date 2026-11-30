package dev.gsm.features.general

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

    fun buttonSlot(index: Int): Int = WardrobeLogic.equipSlots.first + index

    fun pieceSlots(index: Int): List<Int> = (0 until PIECES).map { piece -> piece * SLOTS_PER_PAGE + index }

    fun page(title: String): WardrobePage {
        val match = pagePattern.find(title) ?: return WardrobePage(1, 1)
        val (current, total) = match.destructured
        return WardrobePage(current.toInt(), total.toInt().coerceAtLeast(1))
    }

    fun slotNumber(page: WardrobePage, index: Int): Int = (page.current - 1) * SLOTS_PER_PAGE + index + 1

    fun state(buttonName: String, item: WardrobeButtonItem): WardrobeSlotState = when {
        buttonName.contains("Equipped") -> WardrobeSlotState.EQUIPPED
        item == WardrobeButtonItem.RED_DYE || buttonName.contains("Locked") -> WardrobeSlotState.LOCKED
        item == WardrobeButtonItem.GRAY_DYE || buttonName.contains("Empty") -> WardrobeSlotState.EMPTY
        else -> WardrobeSlotState.READY
    }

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
