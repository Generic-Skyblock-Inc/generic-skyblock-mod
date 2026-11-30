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
    val viewportWidth = graphics.guiWidth()
    val viewportHeight = graphics.guiHeight()
    val height = 2 * PANEL_PADDING + lines.size * (font.lineHeight + 2) - 2
    if (viewportWidth <= 0 || viewportHeight <= 0) return
    val scale = minOf(1f, viewportWidth.toFloat() / width, viewportHeight.toFloat() / height)
    val scaledWidth = width * scale
    val right = access.`gsm$getLeftPos`() + access.`gsm$getImageWidth`() + PANEL_GAP
    val left = access.`gsm$getLeftPos`() - PANEL_GAP - scaledWidth
    val x = if (right + scaledWidth <= viewportWidth) right.toFloat() else left.coerceAtLeast(0f)
    val y = access.`gsm$getTopPos`().toFloat().coerceIn(0f, (viewportHeight - height * scale).coerceAtLeast(0f))
    val pose = graphics.pose()
    pose.pushMatrix()
    try {
        pose.translate(x, y)
        pose.scale(scale, scale)
        drawOverlayPanel(graphics, 0, 0, width, lines, PANEL_BORDER, 0xF2)
    } finally {
        pose.popMatrix()
    }
}

internal fun panelLine(text: String, color: Int): Component = Component.literal(text).withColor(color and 0xFFFFFF)
