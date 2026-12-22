package dev.gsm.ui.screen

import dev.gsm.ui.skija.UiRect

internal class EditorRowActions(row: UiRect) {
    val delete = UiRect(row.right - BUTTON, row.cy - BUTTON / 2, BUTTON, BUTTON)
    val toggle = UiRect(delete.x - GAP - TOGGLE_WIDTH, row.cy - TOGGLE_HEIGHT / 2, TOGGLE_WIDTH, TOGGLE_HEIGHT)

    companion object {
        private const val BUTTON = 24f
        private const val GAP = 6f
        private const val TOGGLE_WIDTH = 26f
        private const val TOGGLE_HEIGHT = 14f
        const val DIMMED = 0.45f
        const val WIDTH = BUTTON + GAP * 2 + TOGGLE_WIDTH
    }
}
