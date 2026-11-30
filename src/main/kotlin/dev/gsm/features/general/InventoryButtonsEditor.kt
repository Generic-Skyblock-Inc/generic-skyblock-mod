package dev.gsm.features.general

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.ui.skija.UiTheme
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import kotlin.math.floor

internal class InventoryButtonsEditor(private val parent: Screen?) : Screen(Component.literal("inventory buttons")) {
    private val buttons = InventoryButtons.buttons.toMutableList()
    private var selected: Int? = null
    private var dragging = false
    private var grabX = 0
    private var grabY = 0
    private lateinit var iconBox: EditBox
    private lateinit var commandBox: EditBox

    private val frame: InventoryButtonsLogic.Frame
        get() = InventoryButtonsLogic.Frame((width - FRAME_WIDTH) / 2, (height - FRAME_HEIGHT) / 2, FRAME_WIDTH, FRAME_HEIGHT)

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
        addRenderableWidget(Button.builder(Component.literal("done")) { onClose() }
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
        val hint = if (buttons.size >= InventoryButtonsLogic.MAX_BUTTONS) "button limit reached"
            else "click empty space to add · drag to move · right click removes"
        graphics.text(font, hint, MARGIN, height - MARGIN - font.lineHeight, MUTED, false)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (super.mouseClicked(event, doubleClick)) return true
        setFocused(null)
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
        buttons[index] = InventoryButtonsLogic.placed(buttons[index], frame, boxX, boxY)
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) dragging = false
        return super.mouseReleased(event)
    }

    override fun onClose() {
        InventoryButtons.update(buttons)
        minecraft.gui.setScreen(parent)
    }

    override fun isPauseScreen() = false

    private fun addAt(x: Int, y: Int): Int? {
        if (buttons.size >= InventoryButtonsLogic.MAX_BUTTONS) return null
        val area = frame
        if (x in area.left until area.left + area.width && y in area.top until area.top + area.height) return null
        val half = InventoryButtonsLogic.SIZE / 2
        buttons += InventoryButtonsLogic.placed(InventoryButton(0, 0), area, InventoryButtonsLogic.snap(x - half), InventoryButtonsLogic.snap(y - half))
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
