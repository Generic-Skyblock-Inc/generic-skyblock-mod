package dev.gsm.util

import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.mixin.AbstractContainerScreenAccess
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import kotlin.math.ceil
import kotlin.math.floor

private const val SLOT_SIZE = 16
private const val PANEL_PADDING = 4
private const val PANEL_LINE_GAP = 2
private const val SLOT_LABEL_INSET = 1
private const val TEXT_SHADOW_SIZE = 1

internal data class ContainerPanelBounds(val x: Int, val y: Int, val width: Int, val height: Int) {
    val textWidth: Int get() = (width - 2 * PANEL_PADDING).coerceAtLeast(0)
    val textHeight: Int get() = (height - 2 * PANEL_PADDING).coerceAtLeast(0)
}

internal fun overlayViewport(
    screenWidth: Int, screenHeight: Int, offsetX: Float = 0f, offsetY: Float = 0f,
    scaleX: Float = 1f, scaleY: Float = 1f,
): ContainerPanelBounds? {
    if (screenWidth <= 0 || screenHeight <= 0 || !offsetX.isFinite() || !offsetY.isFinite() ||
        !scaleX.isFinite() || !scaleY.isFinite() || scaleX <= 0f || scaleY <= 0f
    ) return null
    val left = ceil(-offsetX / scaleX).toInt()
    val top = ceil(-offsetY / scaleY).toInt()
    val right = floor((screenWidth - offsetX) / scaleX).toInt()
    val bottom = floor((screenHeight - offsetY) / scaleY).toInt()
    return ContainerPanelBounds(left, top, right - left, bottom - top)
}

internal fun placeOverlayPanel(
    x: Int, y: Int, width: Int, height: Int, available: ContainerPanelBounds,
): ContainerPanelBounds? {
    if (width <= 0 || height <= 0 || available.width <= 0 || available.height <= 0) return null
    val fittedWidth = minOf(width, available.width)
    val fittedHeight = minOf(height, available.height)
    return ContainerPanelBounds(
        x.coerceIn(available.x, available.x + available.width - fittedWidth),
        y.coerceIn(available.y, available.y + available.height - fittedHeight),
        fittedWidth, fittedHeight,
    )
}

internal fun placeChestHeader(
    screenWidth: Int, screenHeight: Int, containerLeft: Int, containerTop: Int, containerWidth: Int,
    width: Int, height: Int, rightAligned: Boolean = false,
): ContainerPanelBounds? {
    val x = if (rightAligned) containerLeft + containerWidth - width else containerLeft + (containerWidth - width) / 2
    val available = ContainerPanelBounds(0, 0, screenWidth, minOf(screenHeight, containerTop - PANEL_LINE_GAP))
    return placeOverlayPanel(x, containerTop - height - PANEL_LINE_GAP, width, height, available)
}

internal fun fittedContainerTextScale(
    textWidth: Int, textHeight: Int, availableWidth: Int, availableHeight: Int, maxScale: Float = 1f,
): Float {
    if (textWidth <= 0 || textHeight <= 0 || availableWidth <= 0 || availableHeight <= 0 ||
        !maxScale.isFinite() || maxScale <= 0f
    ) return 0f
    return minOf(
        maxScale, availableWidth.toFloat() / (textWidth + TEXT_SHADOW_SIZE),
        availableHeight.toFloat() / (textHeight + TEXT_SHADOW_SIZE),
    )
}

internal fun fittedSlotLabelScale(textWidth: Int, textHeight: Int, maxScale: Float = 1f): Float =
    fittedContainerTextScale(textWidth, textHeight, SLOT_SIZE - 2 * SLOT_LABEL_INSET, SLOT_SIZE - 2 * SLOT_LABEL_INSET, maxScale)

internal fun AbstractContainerScreen<*>.slotStack(slot: Int): ItemStack = menu.slots.getOrNull(slot)?.item ?: ItemStack.EMPTY

internal fun AbstractContainerScreen<*>.chestSlots(): List<Slot> {
    val chest = menu as? ChestMenu ?: return emptyList()
    return chest.slots.subList(0, chest.rowCount * 9)
}

internal class SlotHighlightColors(color: Int, fillAlpha: Int, borderAlpha: Int) {
    val fill = ColorUtil.withAlpha(color, fillAlpha)
    val border = ColorUtil.withAlpha(color, borderAlpha)
}

internal fun ContainerRenderEvent.highlightSlot(slot: Slot, color: Int, label: String? = null, fillAlpha: Int = 0x34) {
    val colors = SlotHighlightColors(color, fillAlpha, 0xC0)
    drawSlotHighlight(
        graphics, slotScreenX(screen, slot), slotScreenY(screen, slot),
        colors.fill, colors.border, label,
    )
}

fun highlightSlotAt(
    graphics: GuiGraphicsExtractor, x: Int, y: Int, color: Int,
    fillAlpha: Int = 0x34, borderAlpha: Int = 0xC8, label: String? = null,
) {
    val colors = SlotHighlightColors(color, fillAlpha, borderAlpha)
    drawSlotHighlight(graphics, x, y, colors.fill, colors.border, label)
}

fun ContainerRenderEvent.BeforeSlots.highlightSlot(slot: Slot, color: Int, fillAlpha: Int = 0x34, borderAlpha: Int = 0xC8) {
    highlightSlotAt(graphics, slot.x, slot.y, color, fillAlpha, borderAlpha)
}

fun ContainerRenderEvent.dimSlot(slot: Slot, alpha: Int = 0x9E) {
    val x = slotScreenX(screen, slot)
    val y = slotScreenY(screen, slot)
    graphics.fill(x, y, x + SLOT_SIZE, y + SLOT_SIZE, ColorUtil.withAlpha(0, alpha))
}

private fun drawSlotHighlight(graphics: GuiGraphicsExtractor, x: Int, y: Int, fill: Int, border: Int, label: String?) {
    graphics.fill(x, y, x + SLOT_SIZE, y + SLOT_SIZE, fill)
    graphics.outline(x, y, SLOT_SIZE, SLOT_SIZE, border)
    if (label != null) drawSlotLabel(graphics, x, y, label, -1, 1f, SlotLabelAlignment.CENTER)
}

fun slotScreenX(screen: AbstractContainerScreen<*>, slot: Slot): Int =
    (screen as AbstractContainerScreenAccess).`gsm$getLeftPos`() + slot.x

fun slotScreenY(screen: AbstractContainerScreen<*>, slot: Slot): Int =
    (screen as AbstractContainerScreenAccess).`gsm$getTopPos`() + slot.y

fun drawFittedSlotBadge(graphics: GuiGraphicsExtractor, x: Int, y: Int, text: String, color: Int, scale: Float = 0.6f, topLeft: Boolean = true) {
    drawSlotLabel(graphics, x, y, text, color, scale, if (topLeft) SlotLabelAlignment.LEFT else SlotLabelAlignment.RIGHT)
}

private enum class SlotLabelAlignment { LEFT, RIGHT, CENTER }

private fun drawSlotLabel(
    graphics: GuiGraphicsExtractor, x: Int, y: Int, text: String, color: Int, scale: Float, alignment: SlotLabelAlignment,
) {
    if (text.isEmpty()) return
    val font = Minecraft.getInstance().font
    val textWidth = font.width(text)
    val fittedScale = fittedSlotLabelScale(textWidth, font.lineHeight, scale)
    if (fittedScale <= 0f) return
    val width = (textWidth + TEXT_SHADOW_SIZE) * fittedScale
    val height = (font.lineHeight + TEXT_SHADOW_SIZE) * fittedScale
    val left = when (alignment) {
        SlotLabelAlignment.LEFT -> x + SLOT_LABEL_INSET.toFloat()
        SlotLabelAlignment.RIGHT -> x + SLOT_SIZE - SLOT_LABEL_INSET - width
        SlotLabelAlignment.CENTER -> x + (SLOT_SIZE - width) / 2
    }
    val top = if (alignment == SlotLabelAlignment.CENTER) y + (SLOT_SIZE - height) / 2 else y + SLOT_LABEL_INSET.toFloat()
    val pose = graphics.pose()
    graphics.enableScissor(x, y, x + SLOT_SIZE, y + SLOT_SIZE)
    pose.pushMatrix()
    try {
        pose.translate(left, top)
        pose.scale(fittedScale, fittedScale)
        graphics.text(font, text, 0, 0, color, true)
    } finally {
        pose.popMatrix()
        graphics.disableScissor()
    }
}

fun drawOverlayPanel(graphics: GuiGraphicsExtractor, x: Int, y: Int, width: Int, lines: List<Component>, borderColor: Int, bgAlpha: Int) {
    if (lines.isEmpty() || width <= 0) return
    val font = Minecraft.getInstance().font
    val lineHeight = font.lineHeight + PANEL_LINE_GAP
    val pose = graphics.pose()
    val viewport = overlayViewport(graphics.guiWidth(), graphics.guiHeight(), pose.m20(), pose.m21(), pose.m00(), pose.m11()) ?: return
    val bounds = placeOverlayPanel(x, y, width, panelHeight(lines.size, lineHeight), viewport) ?: return
    drawPanel(graphics, bounds, lines, borderColor, bgAlpha)
}

private fun drawPanel(
    graphics: GuiGraphicsExtractor, bounds: ContainerPanelBounds, lines: List<Component>, borderColor: Int, bgAlpha: Int,
) {
    val font = Minecraft.getInstance().font
    val lineHeight = font.lineHeight + PANEL_LINE_GAP
    val (x, y, width, height) = bounds
    val background = ColorUtil.withAlpha(0x171C20, bgAlpha)
    graphics.fill(x, y, x + width, y + height, background)
    graphics.outline(x, y, width, height, borderColor)
    if (bounds.textWidth <= 0 || bounds.textHeight <= 0) return
    graphics.enableScissor(x + PANEL_PADDING, y + PANEL_PADDING, x + width - PANEL_PADDING, y + height - PANEL_PADDING)
    try {
        for ((index, line) in lines.withIndex()) {
            val remainingHeight = bounds.textHeight - index * lineHeight
            if (remainingHeight < font.lineHeight) break
            val scale = fittedContainerTextScale(font.width(line), font.lineHeight, bounds.textWidth, remainingHeight)
            if (scale <= 0f) continue
            val pose = graphics.pose()
            pose.pushMatrix()
            try {
                pose.translate((x + PANEL_PADDING).toFloat(), (y + PANEL_PADDING + index * lineHeight).toFloat())
                pose.scale(scale, scale)
                graphics.text(font, line, 0, 0, -1, true)
            } finally {
                pose.popMatrix()
            }
        }
    } finally {
        graphics.disableScissor()
    }
}

fun drawChestHeader(
    graphics: GuiGraphicsExtractor, screen: AbstractContainerScreen<*>, lines: List<Component>, borderColor: Int, bgAlpha: Int = 0xCC,
    rightAligned: Boolean = false,
) {
    val guiWidth = graphics.guiWidth()
    if (lines.isEmpty() || guiWidth <= 0) return
    val font = Minecraft.getInstance().font
    val preferredWidth = lines.maxOf { font.width(it) } + 2 * PANEL_PADDING + TEXT_SHADOW_SIZE
    val height = panelHeight(lines.size, font.lineHeight + PANEL_LINE_GAP)
    val bounds = screen as AbstractContainerScreenAccess
    val placement = placeChestHeader(
        guiWidth, graphics.guiHeight(), bounds.`gsm$getLeftPos`(), bounds.`gsm$getTopPos`(), bounds.`gsm$getImageWidth`(),
        preferredWidth, height, rightAligned,
    ) ?: return
    drawPanel(graphics, placement, lines, borderColor, bgAlpha)
}

private fun panelHeight(lineCount: Int, lineHeight: Int): Int =
    2 * PANEL_PADDING + lineCount * lineHeight - PANEL_LINE_GAP + TEXT_SHADOW_SIZE
