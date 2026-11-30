package dev.gsm.features.farming

import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.features.economy.drawSidePanel as drawPlacedSidePanel
import net.minecraft.network.chat.Component

internal fun ContainerRenderEvent.drawSidePanel(lines: List<Component>) =
    drawPlacedSidePanel(lines, 0xFF475761.toInt(), 0xF2)

internal fun panelLine(text: String, color: Int): Component = Component.literal(text).withColor(color and 0xFFFFFF)
