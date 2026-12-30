package dev.gsm.util

import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.mixin.InventoryButtonsScreenAccess
import dev.gsm.mixin.SlotAccess
import dev.gsm.ui.hud.HudRect
import dev.gsm.ui.hud.HudSize
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.ui.skija.roundedOutline
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack

private const val SLOT_SIZE = 16
private const val PANEL_PADDING = 4
private const val PANEL_LINE_GAP = 2
private const val SLOT_LABEL_INSET = 1
private const val SIDE_BUTTON_HEIGHT = 16
private const val SIDE_BUTTON_PADDING = 6
private const val TEXT_SHADOW_SIZE = 1
internal const val SIDE_PANEL_BORDER = 0xFF5F6B7A.toInt()
internal const val SIDE_PANEL_ALPHA = 0xE0
internal const val HIDDEN_SLOT = -100_000

internal data class ContainerPanelBounds(val x: Int, val y: Int, val width: Int, val height: Int) {
    val textWidth: Int get() = (width - 2 * PANEL_PADDING).coerceAtLeast(0)
    val textHeight: Int get() = (height - 2 * PANEL_PADDING).coerceAtLeast(0)

    fun intersects(other: ContainerPanelBounds): Boolean =
        x < other.x + other.width && other.x < x + width && y < other.y + other.height && other.y < y + height

    fun contains(px: Int, py: Int): Boolean = px in x until x + width && py in y until y + height
}

internal fun HudRect.panelBounds(): ContainerPanelBounds {
    val left = floor(x).toInt()
    val top = floor(y).toInt()
    return ContainerPanelBounds(left, top, ceil(right).toInt() - left, ceil(bottom).toInt() - top)
}

internal enum class PanelSide { LEFT, RIGHT }

private val reservations = WeakHashMap<AbstractContainerScreen<*>, MutableSet<ContainerPanelBounds>>()

internal fun beginOverlayFrame(screen: AbstractContainerScreen<*>) {
    reservations[screen]?.clear()
}

internal fun reserveOverlayBounds(screen: AbstractContainerScreen<*>, bounds: ContainerPanelBounds) {
    if (bounds.width > 0 && bounds.height > 0) reservations.getOrPut(screen) { linkedSetOf() }.add(bounds)
}

internal fun occupiedOverlayBounds(screen: AbstractContainerScreen<*>): List<ContainerPanelBounds> =
    reservations[screen]?.toList().orEmpty()

internal fun containerBounds(screen: AbstractContainerScreen<*>): ContainerPanelBounds {
    val access = screen as AbstractContainerScreenAccess
    return ContainerPanelBounds(
        access.`gsm$getLeftPos`(), access.`gsm$getTopPos`(), access.`gsm$getImageWidth`(),
        (screen as InventoryButtonsScreenAccess).`gsm$getImageHeight`(),
    )
}

internal fun placeUnoccupiedPanel(
    preferred: ContainerPanelBounds, area: ContainerPanelBounds, occupied: List<ContainerPanelBounds>,
): ContainerPanelBounds? {
    if (preferred.width !in 1..area.width || preferred.height !in 1..area.height) return null
    val xRange = area.x..area.x + area.width - preferred.width
    val yRange = area.y..area.y + area.height - preferred.height
    val x = preferred.x.coerceIn(xRange)
    val y = preferred.y.coerceIn(yRange)
    val first = preferred.copy(x = x, y = y)
    if (occupied.none(first::intersects)) return first
    val xs = mutableSetOf(x, xRange.first, xRange.last)
    val ys = mutableSetOf(y, yRange.first, yRange.last)
    for (rect in occupied) {
        xs += rect.x - preferred.width
        xs += rect.x + rect.width
        ys += rect.y - preferred.height
        ys += rect.y + rect.height
    }
    var best: ContainerPanelBounds? = null
    var distance = Int.MAX_VALUE
    for (left in xs) for (top in ys) {
        val offset = abs(left - x) + abs(top - y)
        if (left !in xRange || top !in yRange || offset >= distance) continue
        val candidate = first.copy(x = left, y = top)
        if (occupied.none(candidate::intersects)) {
            best = candidate
            distance = offset
        }
    }
    return best
}

internal fun placeFittedSidePanel(
    chest: ContainerPanelBounds, screenWidth: Int, screenHeight: Int, width: Int, height: Int, occupied: List<ContainerPanelBounds>,
): ContainerPanelBounds? {
    val sides = listOf(PanelSide.RIGHT to screenWidth - (chest.x + chest.width) - 2, PanelSide.LEFT to chest.x - 2)
    val ordered = sides.sortedByDescending { (side, space) -> minOf(if (side == PanelSide.RIGHT) space + 1 else space, width) }
    for ((side, space) in ordered) {
        val fitted = minOf(width, space)
        if (fitted < minOf(width, 40)) continue
        val bounds = placeSidePanel(chest, screenWidth, screenHeight, side, fitted, height, chest.y, occupied)
        if (bounds != null) return bounds
    }
    return null
}

internal fun placeSidePanel(
    container: ContainerPanelBounds, screenWidth: Int, screenHeight: Int, preferredSide: PanelSide,
    width: Int, height: Int, preferredY: Int, occupied: List<ContainerPanelBounds>,
): ContainerPanelBounds? {
    val leftEdge = (container.x - PANEL_LINE_GAP).coerceIn(0, screenWidth)
    val rightEdge = (container.x + container.width + PANEL_LINE_GAP).coerceIn(0, screenWidth)
    fun place(side: PanelSide): ContainerPanelBounds? {
        val area = if (side == PanelSide.LEFT) ContainerPanelBounds(0, 0, leftEdge, screenHeight)
        else ContainerPanelBounds(rightEdge, 0, screenWidth - rightEdge, screenHeight)
        val x = if (side == PanelSide.LEFT) leftEdge - width else rightEdge
        return placeUnoccupiedPanel(ContainerPanelBounds(x, preferredY, width, height), area, occupied)
    }
    return place(preferredSide) ?: place(if (preferredSide == PanelSide.LEFT) PanelSide.RIGHT else PanelSide.LEFT)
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
    width: Int, height: Int, rightAligned: Boolean = false, occupied: List<ContainerPanelBounds> = emptyList(),
): ContainerPanelBounds? {
    val x = if (rightAligned) containerLeft + containerWidth - width else containerLeft + (containerWidth - width) / 2
    val available = ContainerPanelBounds(0, 0, screenWidth, minOf(screenHeight, containerTop - PANEL_LINE_GAP))
    val preferred = placeOverlayPanel(x, containerTop - height - PANEL_LINE_GAP, width, height, available) ?: return null
    return placeUnoccupiedPanel(preferred, available, occupied)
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

internal fun moveSlot(slot: Slot, x: Int, y: Int) {
    val access = slot as SlotAccess
    access.`gsm$setX`(x)
    access.`gsm$setY`(y)
}

fun slotScreenX(screen: AbstractContainerScreen<*>, slot: Slot): Int =
    (screen as AbstractContainerScreenAccess).`gsm$getLeftPos`() + slot.x

fun slotScreenY(screen: AbstractContainerScreen<*>, slot: Slot): Int =
    (screen as AbstractContainerScreenAccess).`gsm$getTopPos`() + slot.y

fun drawFittedSlotBadge(graphics: GuiGraphicsExtractor, x: Int, y: Int, text: String, color: Int, scale: Float = 0.6f, topLeft: Boolean = true) {
    drawSlotLabel(graphics, x, y, text, color, scale, if (topLeft) SlotLabelAlignment.LEFT else SlotLabelAlignment.RIGHT)
}

fun drawCenteredSlotLabel(graphics: GuiGraphicsExtractor, x: Int, y: Int, text: String, color: Int) {
    drawSlotLabel(graphics, x, y, text, color, 1f, SlotLabelAlignment.CENTER)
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
    RoundedBoxes.outlined(graphics, x, y, x + width, y + height, background, borderColor)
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

internal fun ContainerRenderEvent.drawSideButton(label: String): ContainerPanelBounds? {
    val font = Minecraft.getInstance().font
    val labelWidth = font.width(label)
    val bounds = placeFittedSidePanel(
        containerBounds(screen), screen.width, screen.height, labelWidth + 2 * SIDE_BUTTON_PADDING, SIDE_BUTTON_HEIGHT,
        occupiedOverlayBounds(screen),
    ) ?: return null
    val (x, y, width, height) = bounds
    reserveOverlayBounds(screen, bounds.copy(height = bounds.height + PANEL_LINE_GAP))
    val hovered = bounds.contains(mouseX, mouseY)
    graphics.roundedFill(x, y, x + width, y + height, if (hovered) UiTheme.pressed else UiTheme.raised, RoundedBoxes.CONTROL_RADIUS)
    graphics.roundedOutline(x, y, width, height, if (hovered) UiTheme.secondary else SIDE_PANEL_BORDER, RoundedBoxes.CONTROL_RADIUS)
    val scale = fittedContainerTextScale(labelWidth, font.lineHeight, width - 2 * SIDE_BUTTON_PADDING + TEXT_SHADOW_SIZE, height)
    val pose = graphics.pose()
    pose.pushMatrix()
    try {
        pose.translate(floor(x + (width - labelWidth * scale) / 2), floor(y + (height - font.lineHeight * scale) / 2) + 1)
        pose.scale(scale, scale)
        graphics.text(font, label, 0, 0, UiTheme.text, false)
    } finally {
        pose.popMatrix()
    }
    return bounds
}

internal fun ContainerRenderEvent.drawSidePanel(
    lines: List<Component>, border: Int = SIDE_PANEL_BORDER, alpha: Int = SIDE_PANEL_ALPHA,
) {
    if (lines.isEmpty()) return
    val font = Minecraft.getInstance().font
    val width = lines.maxOf(font::width) + 9
    val height = 7 + lines.size * (font.lineHeight + 2)
    val bounds = placeFittedSidePanel(containerBounds(screen), screen.width, screen.height, width, height, occupiedOverlayBounds(screen)) ?: return
    reserveOverlayBounds(screen, bounds)
    drawOverlayPanel(graphics, bounds.x, bounds.y, bounds.width, lines, border, alpha)
}

fun drawChestHeader(
    graphics: GuiGraphicsExtractor, screen: AbstractContainerScreen<*>, lines: List<Component>, borderColor: Int, bgAlpha: Int = 0xCC,
    rightAligned: Boolean = false,
) {
    val guiWidth = graphics.guiWidth()
    if (lines.isEmpty() || guiWidth <= 0) return
    val panel = headerPanelBounds(lines)
    val bounds = screen as AbstractContainerScreenAccess
    val placement = placeChestHeader(
        guiWidth, graphics.guiHeight(), bounds.`gsm$getLeftPos`(), bounds.`gsm$getTopPos`(), bounds.`gsm$getImageWidth`(),
        panel.width, panel.height, rightAligned, occupiedOverlayBounds(screen),
    ) ?: return
    reserveOverlayBounds(screen, placement)
    drawPanel(graphics, placement, lines, borderColor, bgAlpha)
}

private fun headerPanelBounds(lines: List<Component>): ContainerPanelBounds {
    val font = Minecraft.getInstance().font
    val width = lines.maxOf { font.width(it) } + 2 * PANEL_PADDING + TEXT_SHADOW_SIZE
    return ContainerPanelBounds(0, 0, width, panelHeight(lines.size, font.lineHeight + PANEL_LINE_GAP))
}

internal fun headerPanelSize(lines: List<Component>): HudSize =
    headerPanelBounds(lines).let { HudSize(it.width.toFloat(), it.height.toFloat()) }

internal fun drawHeaderPanel(
    graphics: GuiGraphicsExtractor, rect: HudRect, scale: Float, lines: List<Component>, borderColor: Int, bgAlpha: Int,
) {
    val pose = graphics.pose()
    pose.pushMatrix()
    try {
        pose.translate(rect.x, rect.y)
        pose.scale(scale, scale)
        drawPanel(graphics, headerPanelBounds(lines), lines, borderColor, bgAlpha)
    } finally {
        pose.popMatrix()
    }
}

private fun panelHeight(lineCount: Int, lineHeight: Int): Int =
    2 * PANEL_PADDING + lineCount * lineHeight - PANEL_LINE_GAP + TEXT_SHADOW_SIZE
