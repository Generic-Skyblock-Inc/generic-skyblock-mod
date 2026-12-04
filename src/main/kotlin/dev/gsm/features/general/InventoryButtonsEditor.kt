package dev.gsm.features.general

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.features.overlay.OVERLAY_CONTROLS_PHASE
import dev.gsm.features.overlay.OverlayPresses
import dev.gsm.features.overlay.registerBefore
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.ui.skija.roundedOutline
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.InputUtil
import dev.gsm.util.occupiedOverlayBounds
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.fabricmc.fabric.api.event.Event
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.components.AbstractWidget
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import kotlin.math.floor

internal class InventoryButtonsEditor(private val returnTo: Screen?) {
    private val draft = InventoryButtonDraft(InventoryButtons.buttons)
    private val buttons = draft.buttons
    private val presses = OverlayPresses()
    private var blocked: InventoryButtonsLogic.Box? = null
    private var saveFailed = false
    private var selected: Int? = null
    private var dragging = false
    private var grabX = 0
    private var grabY = 0
    private var occupied: List<ContainerPanelBounds> = emptyList()
    private var widgets: List<AbstractWidget> = emptyList()
    private lateinit var iconBox: EditBox
    private lateinit var commandBox: EditBox

    var screen: AbstractContainerScreen<*>? = null
        private set

    fun attach(target: AbstractContainerScreen<*>) {
        screen = target
        val font = Minecraft.getInstance().font
        iconBox = EditBox(font, MARGIN, MARGIN, ICON_WIDTH, FIELD_HEIGHT, Component.literal("icon"))
        iconBox.setHint(Component.literal("item id"))
        iconBox.setMaxLength(64)
        iconBox.setResponder { text -> edit { it.copy(icon = InventoryButtonsLogic.cleanIcon(text)) } }
        commandBox = EditBox(font, MARGIN * 2 + ICON_WIDTH, MARGIN, COMMAND_WIDTH, FIELD_HEIGHT, Component.literal("command"))
        commandBox.setHint(Component.literal("command like /pets"))
        commandBox.setMaxLength(InventoryButtonsLogic.MAX_COMMAND_LENGTH)
        commandBox.setResponder { text -> edit { it.copy(command = InventoryButtonsLogic.cleanCommand(text)) } }
        val done = Button.builder(Component.literal("done")) { finish() }
            .bounds(target.width - MARGIN - DONE_WIDTH, MARGIN, DONE_WIDTH, FIELD_HEIGHT).build()
        widgets = listOf(iconBox, commandBox, done)
        Screens.getWidgets(target).addAll(widgets)
        loadFields()

        ScreenMouseEvents.allowMouseClick(target).registerBefore(EDITOR_PHASE, LATER_PHASES, ScreenMouseEvents.AllowMouseClick { _, event -> !presses.press(event.button(), mouseClicked(target, event)) })
        ScreenMouseEvents.allowMouseDrag(target).registerBefore(EDITOR_PHASE, LATER_PHASES, ScreenMouseEvents.AllowMouseDrag { _, event, _, _ -> !presses.owns(event.button()) || !mouseDragged(target, event) })
        ScreenMouseEvents.allowMouseRelease(target).registerBefore(EDITOR_PHASE, LATER_PHASES, ScreenMouseEvents.AllowMouseRelease { _, event ->
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) dragging = false
            !presses.release(event.button())
        })
        ScreenKeyboardEvents.allowKeyPress(target).registerBefore(EDITOR_PHASE, LATER_PHASES, ScreenKeyboardEvents.AllowKeyPress { _, key -> !keyPressed(target, key) })
    }

    fun render(event: ContainerRenderEvent) {
        val target = event.screen
        val frame = InventoryButtons.frame(target)
        occupied = occupiedOverlayBounds(target) + target.menu.slots.filter { it.isActive }.map {
            ContainerPanelBounds(slotScreenX(target, it) - 1, slotScreenY(target, it) - 1, InventoryButtonsLogic.SIZE, InventoryButtonsLogic.SIZE)
        }
        val graphics = event.graphics
        for ((index, button) in buttons.withIndex()) {
            val box = InventoryButtonsLogic.box(button, frame)
            InventoryButtons.drawButton(graphics, button, box, box.contains(event.mouseX, event.mouseY), selected = index == selected)
        }
        blocked?.let { box -> graphics.roundedOutline(box.x, box.y, InventoryButtonsLogic.SIZE, InventoryButtonsLogic.SIZE, UiTheme.error, RoundedBoxes.CONTROL_RADIUS) }
        val hint = when {
            saveFailed -> "couldnt save buttons, try again"
            blocked != null -> "that spot is taken"
            buttons.size >= InventoryButtonsLogic.MAX_BUTTONS -> "button limit reached"
            else -> "click empty space to add, drag to move, right click removes, esc cancels"
        }
        val font = Minecraft.getInstance().font
        val hintY = MARGIN + FIELD_HEIGHT + HINT_GAP
        graphics.roundedFill(MARGIN - HINT_PADDING, hintY - HINT_PADDING, MARGIN + font.width(hint) + HINT_PADDING, hintY + font.lineHeight + HINT_PADDING, HINT_BACKING)
        graphics.text(font, hint, MARGIN, hintY, UiTheme.text, false)
    }

    private fun mouseClicked(target: AbstractContainerScreen<*>, event: MouseButtonEvent): Boolean {
        if (widgets.any { it.isMouseOver(event.x(), event.y()) }) return false
        val x = floor(event.x()).toInt()
        val y = floor(event.y()).toInt()
        val frame = InventoryButtons.frame(target)
        val hit = InventoryButtonsLogic.hit(buttons, frame, x, y)
        val insideMenu = x in frame.left until frame.left + frame.width && y in frame.top until frame.top + frame.height
        if (hit == null && insideMenu) return false
        target.setFocused(null)
        blocked = null
        saveFailed = false
        when (event.button()) {
            InputConstants.MOUSE_BUTTON_RIGHT -> if (hit != null) {
                buttons.removeAt(hit)
                selected = null
                loadFields()
            }
            InputConstants.MOUSE_BUTTON_LEFT -> {
                val index = hit ?: addAt(target, x, y)
                selected = index
                if (index != null) {
                    val box = InventoryButtonsLogic.box(buttons[index], frame)
                    dragging = true
                    grabX = x - box.x
                    grabY = y - box.y
                }
                loadFields()
            }
        }
        return true
    }

    private fun mouseDragged(target: AbstractContainerScreen<*>, event: MouseButtonEvent): Boolean {
        val index = selected
        if (!dragging || index == null || event.button() != InputConstants.MOUSE_BUTTON_LEFT) return true
        val box = InventoryButtonsLogic.Box(
            InventoryButtonsLogic.snap(floor(event.x()).toInt() - grabX),
            InventoryButtonsLogic.snap(floor(event.y()).toInt() - grabY),
        )
        if (canPlace(target, box, index)) buttons[index] = InventoryButtonsLogic.placed(buttons[index], InventoryButtons.frame(target), box.x, box.y)
        return true
    }

    private fun keyPressed(target: AbstractContainerScreen<*>, key: KeyEvent): Boolean {
        if (key.isEscape || !InputUtil.hasFocusedTextField(target)) return false
        target.focused?.keyPressed(key)
        return true
    }

    private fun finish() {
        val target = screen ?: return
        if (!draft.close(save = true, InventoryButtons::update)) {
            saveFailed = true
            return
        }
        Minecraft.getInstance().gui.setScreen(returnTo.takeUnless { it === target })
    }

    private fun canPlace(target: AbstractContainerScreen<*>, box: InventoryButtonsLogic.Box, moving: Int?): Boolean {
        val frame = InventoryButtons.frame(target)
        val taken = occupied + buttons.mapIndexedNotNull { index, button ->
            if (index == moving) null else InventoryButtonsLogic.box(button, frame).bounds
        } + widgets.map { ContainerPanelBounds(it.x, it.y, it.width, it.height) }
        val fits = box.x >= 0 && box.y >= 0 && box.x + InventoryButtonsLogic.SIZE <= target.width &&
            box.y + InventoryButtonsLogic.SIZE <= target.height && InventoryButtonsLogic.canPlace(box, frame, taken)
        blocked = box.takeUnless { fits }
        return fits
    }

    private fun addAt(target: AbstractContainerScreen<*>, x: Int, y: Int): Int? {
        if (buttons.size >= InventoryButtonsLogic.MAX_BUTTONS) return null
        val half = InventoryButtonsLogic.SIZE / 2
        val box = InventoryButtonsLogic.Box(InventoryButtonsLogic.snap(x - half), InventoryButtonsLogic.snap(y - half))
        if (!canPlace(target, box, null)) return null
        buttons += InventoryButtonsLogic.placed(InventoryButton(0, 0), InventoryButtons.frame(target), box.x, box.y)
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
        val EDITOR_PHASE: Identifier = Identifier.fromNamespaceAndPath("gsm", "inventory_buttons_editor")
        val LATER_PHASES = listOf(OVERLAY_CONTROLS_PHASE, Event.DEFAULT_PHASE)
        const val MARGIN = 8
        const val FIELD_HEIGHT = 18
        const val ICON_WIDTH = 110
        const val COMMAND_WIDTH = 200
        const val DONE_WIDTH = 50
        const val HINT_GAP = 6
        const val HINT_PADDING = 3
        const val HINT_BACKING = 0xC0000000.toInt()
    }
}
