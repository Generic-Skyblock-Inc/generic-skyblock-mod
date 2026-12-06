package dev.gsm.command

import com.mojang.brigadier.Message
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.renderer.Rect2i

internal object CommandDescriptionOverlay {
    private const val ROW_HEIGHT = 12
    private const val GAP = 2
    private const val CHAT_POPUP_FILL = 0xD0000000.toInt()
    private const val DESCRIPTION_COLOR = 0xFFAAAAAA.toInt()

    @JvmStatic
    fun extract(graphics: GuiGraphicsExtractor, list: Rect2i, selectedRow: Int, tooltip: Message?, mouseX: Int, mouseY: Int) {
        val description = (tooltip as? CommandDescription)?.text ?: return
        if (list.contains(mouseX, mouseY)) return
        val font = Minecraft.getInstance().font
        val width = font.width(description)
        val x = minOf(list.x + list.width + GAP, graphics.guiWidth() - width - 1)
        val y = list.y + selectedRow * ROW_HEIGHT
        graphics.fill(x - 1, y, x + width + 1, y + ROW_HEIGHT, CHAT_POPUP_FILL)
        graphics.text(font, description, x, y + 2, DESCRIPTION_COLOR)
    }
}
