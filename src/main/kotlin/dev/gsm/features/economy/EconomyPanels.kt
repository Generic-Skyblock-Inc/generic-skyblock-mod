package dev.gsm.features.economy

import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.drawOverlayPanel
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component

private const val SIDE_PANEL_GAP = 4
private const val SIDE_PANEL_PADDING = 8
private const val SIDE_PANEL_BORDER = 0xFF5F6B7A.toInt()
private const val SIDE_PANEL_ALPHA = 0xE0

internal fun ContainerRenderEvent.drawSidePanel(lines: List<Component>) {
    if (lines.isEmpty()) return
    val bounds = screen as AbstractContainerScreenAccess
    val font = Minecraft.getInstance().font
    val width = lines.maxOf { font.width(it) } + SIDE_PANEL_PADDING
    val x = bounds.`gsm$getLeftPos`() + bounds.`gsm$getImageWidth`() + SIDE_PANEL_GAP
    drawOverlayPanel(graphics, x, bounds.`gsm$getTopPos`(), width, lines, SIDE_PANEL_BORDER, SIDE_PANEL_ALPHA)
}
