package dev.gsm.features.general

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.containerBounds
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import kotlin.math.floor

internal class InventoryButtonsEditor(private val parent: Screen?) : Screen(Component.literal("inventory buttons")) {
    private val draft = InventoryButtonDraft(InventoryButtons.buttons)
    private val buttons = draft.buttons
    private var blocked: InventoryButtonsLogic.Box? = null
    private var saveFailed = false
    private var selected: Int? = null
    private var dragging = false
    private var grabX = 0
    private var grabY = 0
    private lateinit var iconBox: EditBox
    private lateinit var commandBox: EditBox

    private val frame: InventoryButtonsLogic.Frame
        get() {
            val area = (parent as? AbstractContainerScreen<*>)?.let(::containerBounds)
            val w = area?.width ?: FRAME_WIDTH
            val h = area?.height ?: FRAME_HEIGHT
            return InventoryButtonsLogic.Frame((width - w) / 2, (height - h) / 2, w, h)
        }

    override fun init() {
        iconBox = EditBox(font, MARGIN, MARGIN, ICON_WIDTH, FIELD_HEIGHT, Component.literal("icon"))
        iconBox.setHint(Component.literal("item id"))
        iconBox.setMaxLength(64)
        iconBox.setResponder { text -> edit { it.copy(icon = InventoryButtonsLogic.cleanIcon(text)) } }
        commandBox = EditBox(font, MARGIN * 2 + ICON_WIDTH, MARGIN, COMMAND_WIDTH, FIELD_HEIGHT, Component.literal("command"))
        commandBox.setHint(Component.literal("command like /pets"))
        commandBox.setMaxLength(InventoryButtonsLogic.MAX_COMMAND_LENGTH)
        commandBox.setResponder { text -> edit { it.copy(command = InventoryButtonsLogic.cleanCommand(text)) } }
        addRenderableWidget(iconBox)
        addRenderableWidget(commandBox)
        addRenderableWidget(Button.builder(Component.literal("done")) { close(save = true) }
            .bounds(width - MARGIN - DONE_WIDTH, MARGIN, DONE_WIDTH, FIELD_HEIGHT).build())
        loadFields()
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, a)
        val area = frame
        graphics.fill(area.left, area.top, area.left + area.width, area.top + area.height, FRAME_FILL)
        graphics.outline(area.left, area.top, area.width, area.height, UiTheme.outline)
        graphics.centeredText(font, "inventory", area.centerX, area.centerY - font.lineHeight / 2, MUTED)
        for ((index, button) in buttons.withIndex()) {
            val box = InventoryButtonsLogic.box(button, area)
            InventoryButtons.drawButton(graphics, button, box, box.contains(mouseX, mouseY), selected = index == selected)
        }
        blocked?.let { box ->
            graphics.outline(box.x, box.y, InventoryButtonsLogic.SIZE, InventoryButtonsLogic.SIZE, UiTheme.error)
        }
        val hint = if (saveFailed) "couldnt save buttons, try again"
            else if (blocked != null) "place buttons in free space outside the inventory"
            else if (buttons.size >= InventoryButtonsLogic.MAX_BUTTONS) "button limit reached"
            else "click empty space to add, drag to move, right click removes"
        graphics.text(font, hint, MARGIN, height - MARGIN - font.lineHeight, MUTED, false)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (super.mouseClicked(event, doubleClick)) return true
        setFocused(null)
        blocked = null
        saveFailed = false
        val x = floor(event.x()).toInt()
        val y = floor(event.y()).toInt()
        val hit = InventoryButtonsLogic.hit(buttons, frame, x, y)
        when (event.button()) {
            InputConstants.MOUSE_BUTTON_RIGHT -> {
                if (hit == null) return false
                buttons.removeAt(hit)
                selected = null
                loadFields()
                return true
            }
            InputConstants.MOUSE_BUTTON_LEFT -> {
                val index = hit ?: addAt(x, y) ?: return false
                val box = InventoryButtonsLogic.box(buttons[index], frame)
                selected = index
                dragging = true
                grabX = x - box.x
                grabY = y - box.y
                loadFields()
                return true
            }
        }
        return false
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        val index = selected
        if (!dragging || index == null || event.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseDragged(event, dx, dy)
        val boxX = InventoryButtonsLogic.snap(floor(event.x()).toInt() - grabX)
        val boxY = InventoryButtonsLogic.snap(floor(event.y()).toInt() - grabY)
        val box = InventoryButtonsLogic.Box(boxX, boxY)
        if (canPlace(box, index)) buttons[index] = InventoryButtonsLogic.placed(buttons[index], frame, boxX, boxY)
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) dragging = false
        return super.mouseReleased(event)
    }

    override fun onClose() = close(save = false)

    private fun close(save: Boolean) {
        if (draft.close(save, InventoryButtons::update)) minecraft.gui.setScreen(parent) else saveFailed = true
    }

    private fun canPlace(box: InventoryButtonsLogic.Box, moving: Int?): Boolean {
        val area = frame
        val occupied = buttons.mapIndexedNotNull { index, button -> if (index == moving) null else InventoryButtonsLogic.box(button, area).bounds }.toMutableList()
        (parent as? AbstractContainerScreen<*>)?.menu?.slots?.filter { it.isActive }?.forEach {
            occupied += ContainerPanelBounds(area.left + it.x - 1, area.top + it.y - 1, InventoryButtonsLogic.SIZE, InventoryButtonsLogic.SIZE)
        }
        val fits = box.x >= 0 && box.y >= 0 && box.x + InventoryButtonsLogic.SIZE <= width && box.y + InventoryButtonsLogic.SIZE <= height &&
            children().filterIsInstance<AbstractWidget>().none {
                box.bounds.intersects(ContainerPanelBounds(it.x, it.y, it.width, it.height))
            } && InventoryButtonsLogic.canPlace(box, area, occupied)
        blocked = box.takeUnless { fits }
        return fits
    }

    override fun isPauseScreen() = false

    private fun addAt(x: Int, y: Int): Int? {
        if (buttons.size >= InventoryButtonsLogic.MAX_BUTTONS) return null
        val area = frame
        val half = InventoryButtonsLogic.SIZE / 2
        val box = InventoryButtonsLogic.Box(InventoryButtonsLogic.snap(x - half), InventoryButtonsLogic.snap(y - half))
        if (!canPlace(box, null)) return null
        buttons += InventoryButtonsLogic.placed(InventoryButton(0, 0), area, box.x, box.y)
        return buttons.lastIndex
    }

    private fun edit(change: (InventoryButton) -> InventoryButton) {
        val index = selected ?: return
        buttons[index] = change(buttons[index])
    }

    private fun loadFields() {
        val button = selected?.let(buttons::getOrNull)
        iconBox.value = button?.icon.orEmpty()
        commandBox.value = button?.command.orEmpty()
        iconBox.setEditable(button != null)
        commandBox.setEditable(button != null)
    }

    private companion object {
        const val MARGIN = 8
        const val FIELD_HEIGHT = 18
        const val ICON_WIDTH = 110
        const val COMMAND_WIDTH = 200
        const val DONE_WIDTH = 50
        const val FRAME_WIDTH = 176
        const val FRAME_HEIGHT = 166
        const val FRAME_FILL = 0x50000000
        const val MUTED = 0xFF888888.toInt()
    }
}
