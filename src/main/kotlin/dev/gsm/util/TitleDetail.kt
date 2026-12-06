package dev.gsm.util

import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.network.chat.Component

internal object TitleDetail {
    var line: Component? = null

    @JvmStatic
    fun clear() {
        line = null
    }

    @JvmStatic
    fun extract(graphics: GuiGraphicsExtractor, font: Font, subtitleY: Int, color: Int) {
        val detail = line ?: return
        val width = font.width(detail)
        graphics.textWithBackdrop(font, detail, -width / 2, subtitleY + font.lineHeight + LINE_GAP, width, color)
    }

    private const val LINE_GAP = 2
}
