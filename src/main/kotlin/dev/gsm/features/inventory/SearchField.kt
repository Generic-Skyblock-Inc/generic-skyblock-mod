package dev.gsm.features.inventory

import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor

internal data class SearchFieldLook(
    val query: String, val active: Boolean, val badge: String, val caret: Int = 0,
    val selectionStart: Int = 0, val selectionEnd: Int = 0,
) {
    constructor(state: ContainerSearchState, badge: String) :
        this(state.query, state.active, badge, state.caret, state.selectionStart, state.selectionEnd)
}

internal object SearchField {
    private const val BADGE_GAP = 4

    fun draw(
        graphics: GuiGraphicsExtractor, left: Int, top: Int, width: Int, height: Int, look: SearchFieldLook,
        fill: Int, border: Int, radius: Float, inset: Int,
    ) {
        val font = Minecraft.getInstance().font
        val right = left + width
        RoundedBoxes.outlined(graphics, left, top, right, top + height, fill, if (look.active) UiTheme.accent else border, radius)
        val prompt = look.query.isEmpty()
        val badgeWidth = font.width(look.badge)
        val textWidth = (width - 2 * inset - if (look.badge.isEmpty()) 0 else badgeWidth + BADGE_GAP).coerceAtLeast(0)
        val beforeCaret = look.query.substring(0, look.caret)
        val start = if (look.active) look.caret - font.plainSubstrByWidth(beforeCaret, (textWidth - 1).coerceAtLeast(0), true).length else 0
        val text = font.plainSubstrByWidth(if (prompt) "search items" else look.query.substring(start), textWidth)
        val textX = left + inset
        val textY = top + (height - font.lineHeight) / 2 + 1
        fun position(index: Int) = textX + font.width(text.substring(0, (index - start).coerceIn(0, text.length)))
        if (look.active && look.selectionStart != look.selectionEnd) {
            graphics.fill(position(look.selectionStart), textY - 1, position(look.selectionEnd), textY + font.lineHeight, UiTheme.selected)
        }
        graphics.text(font, text, textX, textY, if (prompt) UiTheme.muted else UiTheme.text, false)
        graphics.text(font, look.badge, right - inset - badgeWidth, textY, UiTheme.muted, false)
        if (look.active) {
            val caret = position(look.caret)
            graphics.fill(caret, textY - 1, caret + 1, textY + font.lineHeight, UiTheme.accent)
        }
    }
}
