package dev.gsm.ui.screen

import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme

internal object MenuCards {
    const val HEADER_HEIGHT = 56f
    const val CARD_HEIGHT = 52f
    const val CARD_TITLE_Y = 18f
    const val CARD_SUBTITLE_Y = 34f
    const val CARD_GAP = 8f
    const val CARD_PADDING = 14f
    const val TWO_COLUMN_WIDTH = 520f
    const val TOGGLE_HIT_MARGIN = 10f
    const val FRAME_WIDTH = 990f
    const val FRAME_HEIGHT = 620f
    const val FRAME_PIXEL_WIDTH = 1317f
    const val FRAME_SCREEN_MARGIN = 40f

    fun frame(screen: UiRect): UiRect {
        val width = minOf(FRAME_WIDTH, screen.w - 12).coerceAtLeast(0f)
        val height = minOf(FRAME_HEIGHT, screen.h - 12).coerceAtLeast(0f)
        return UiRect((screen.w - width) / 2, (screen.h - height) / 2, width, height)
    }

    fun scale(pixelWidth: Int, pixelHeight: Int, preferred: Float): Float {
        val fit = minOf((pixelWidth - FRAME_SCREEN_MARGIN) / FRAME_WIDTH, (pixelHeight - FRAME_SCREEN_MARGIN) / FRAME_HEIGHT)
        return minOf(preferred * FRAME_PIXEL_WIDTH / FRAME_WIDTH, fit).coerceAtLeast(.25f)
    }

    fun closeBox(header: UiRect): UiRect = UiRect(header.right - FeaturePane.PADDING - 22, header.cy - 14, 28f, 28f)

    fun title(draw: UiDraw, label: String, summary: String, left: Float, cy: Float, right: Float) {
        val width = right - left
        val labelWidth = SkijaFonts.measureWidth(label, UiTheme.titleSize, strong = true)
        val summaryWidth = SkijaFonts.measureWidth(summary, UiTheme.smallSize)
        val gap = 12f
        if (summary.isNotEmpty() && width - summaryWidth - gap >= minOf(labelWidth, 64f)) {
            val reservedLabelWidth = minOf(labelWidth, width - summaryWidth - gap)
            val summaryX = left + reservedLabelWidth + gap
            draw.title(label, left, cy, reservedLabelWidth)
            draw.text(summary, summaryX, cy + 2.5f, UiTheme.muted, UiTheme.smallSize, right - summaryX)
        } else {
            draw.title(label, left, cy, width)
        }
    }

    fun columns(width: Float): Int = if (width >= TWO_COLUMN_WIDTH) 2 else 1

    fun columnWidth(width: Float, columns: Int): Float = (width - CARD_GAP * (columns - 1)) / columns

    fun surface(draw: UiDraw, card: UiRect, interactive: Boolean = true) {
        val over = interactive && draw.hovered(card)
        draw.card(card, if (over && draw.pressed) UiTheme.pressed else if (over) UiTheme.hover else UiTheme.raised)
    }

    fun text(draw: UiDraw, card: UiRect, title: String, subtitle: String, titleColor: Int, textRight: Float) {
        val inner = card.x + CARD_PADDING
        val width = textRight - inner - 6
        if (subtitle.isEmpty()) {
            draw.text(title, inner, card.cy, titleColor, maxWidth = width, strong = true)
            return
        }
        draw.text(title, inner, card.y + CARD_TITLE_Y, titleColor, maxWidth = width, strong = true)
        draw.text(subtitle, inner, card.y + CARD_SUBTITLE_Y, UiTheme.muted, UiTheme.smallSize, width)
    }

    fun toggleHit(card: UiRect, trailing: Float = 0f): UiRect = UiRect(
        card.right - CARD_PADDING - trailing - UiTheme.toggleWidth - TOGGLE_HIT_MARGIN, card.y,
        UiTheme.toggleWidth + TOGGLE_HIT_MARGIN * 2, card.h,
    )

    fun toggle(draw: UiDraw, hit: UiRect, position: Float): UiRect {
        val box = UiRect(hit.x + TOGGLE_HIT_MARGIN, hit.cy - UiTheme.toggleHeight / 2, UiTheme.toggleWidth, UiTheme.toggleHeight)
        draw.toggle(box, position)
        return box
    }
}
