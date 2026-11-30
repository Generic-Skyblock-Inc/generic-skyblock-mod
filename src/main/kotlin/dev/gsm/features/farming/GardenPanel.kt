package dev.gsm.features.farming

import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.drawOverlayPanel
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component

private const val PANEL_PADDING = 4
private const val PANEL_GAP = 6
private const val PANEL_BORDER = 0xFF475761.toInt()

internal fun ContainerRenderEvent.drawSidePanel(lines: List<Component>) {
    if (lines.isEmpty()) return
    val font = Minecraft.getInstance().font
    val width = lines.maxOf(font::width) + 2 * PANEL_PADDING
    val access = screen as AbstractContainerScreenAccess
    val right = access.`gsm$getLeftPos`() + access.`gsm$getImageWidth`() + PANEL_GAP
    val x = if (right + width <= graphics.guiWidth()) right else access.`gsm$getLeftPos`() - PANEL_GAP - width
    drawOverlayPanel(graphics, x, access.`gsm$getTopPos`(), width, lines, PANEL_BORDER, 0xF2)
}

internal fun panelLine(text: String, color: Int): Component = Component.literal(text).withColor(color and 0xFFFFFF)
