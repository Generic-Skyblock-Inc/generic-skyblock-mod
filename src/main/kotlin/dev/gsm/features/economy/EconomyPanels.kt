package dev.gsm.features.economy

import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.PanelSide
import dev.gsm.util.containerBounds
import dev.gsm.util.drawOverlayPanel
import dev.gsm.util.occupiedOverlayBounds
import dev.gsm.util.placeSidePanel
import dev.gsm.util.reserveOverlayBounds
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component

internal fun sidePanelPlacement(
    chest: ContainerPanelBounds, screenWidth: Int, screenHeight: Int, width: Int, height: Int, occupied: List<ContainerPanelBounds>,
): ContainerPanelBounds? {
    val sides = listOf(PanelSide.RIGHT to screenWidth - (chest.x + chest.width) - 2, PanelSide.LEFT to chest.x - 2)
    for ((side, space) in sides.sortedByDescending { minOf(it.second, width) }) {
        val fitted = minOf(width, space)
        if (fitted < minOf(width, 40)) continue
        val bounds = placeSidePanel(chest, screenWidth, screenHeight, side, fitted, height, chest.y, occupied)
        if (bounds != null) return bounds
    }
    return null
}

internal fun ContainerRenderEvent.drawSidePanel(
    lines: List<Component>, border: Int = 0xFF5F6B7A.toInt(), alpha: Int = 0xE0,
) {
    if (lines.isEmpty()) return
    val font = Minecraft.getInstance().font
    val width = lines.maxOf(font::width) + 9
    val height = 7 + lines.size * (font.lineHeight + 2)
    val bounds = sidePanelPlacement(containerBounds(screen), screen.width, screen.height, width, height, occupiedOverlayBounds(screen)) ?: return
    reserveOverlayBounds(screen, bounds)
    drawOverlayPanel(graphics, bounds.x, bounds.y, bounds.width, lines, border, alpha)
}
