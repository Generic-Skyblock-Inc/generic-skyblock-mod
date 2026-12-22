package dev.gsm.features.inventory

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.ui.skija.roundedOutline
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.InputUtil
import dev.gsm.util.OVERLAY_CONTROLS_PHASE
import dev.gsm.util.OverlayPresses
import dev.gsm.util.occupiedOverlayBounds
import dev.gsm.util.registerBefore
import dev.gsm.util.reserveOverlayBounds
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.fabric.api.client.screen.v1.Screens
import net.fabricmc.fabric.api.event.Event
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.EditBox
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import kotlin.math.floor

internal class InventoryButtonsEditor(private val returnTo: Screen?) {
    private enum class Field(
        val label: String, val hint: String, val maxLength: Int,
        val read: (InventoryButton) -> String, val write: (InventoryButton, String) -> InventoryButton,
    ) {
        COMMAND("Command", "like /pets", InventoryButtonsLogic.MAX_COMMAND_LENGTH, { it.command },
            { button, text -> button.copy(command = InventoryButtonsLogic.cleanCommand(text)) }),
        LABEL("Text", "none", InventoryButtonsLogic.MAX_LABEL_LENGTH, { it.label },
            { button, text -> button.copy(label = InventoryButtonsLogic.cleanLabel(text)) }),
        ICON("Icon", "item id", InventoryButtonsLogic.MAX_ICON_LENGTH, { button -> button.icon.takeUnless { it == InventoryButtonsLogic.DEFAULT_ICON }.orEmpty() },
            { button, text -> button.copy(icon = InventoryButtonsLogic.cleanIcon(text)) }),
        MENU("Menu Title", "any menu", InventoryButtonsLogic.MAX_MENU_LENGTH, { it.menu },
            { button, text -> button.copy(menu = InventoryButtonsLogic.cleanMenu(text)) }),
    }

    private class FieldBox(val field: Field, val input: EditBox) {
        var bounds = ContainerPanelBounds(0, 0, 0, 0)
    }

    private class Control(val label: String, val bounds: ContainerPanelBounds, val enabled: Boolean = true, val press: () -> Unit)
    private class Drag(val index: Int, val corner: ButtonAnchor?, val offsetX: Int, val offsetY: Int)

    private val font = Minecraft.getInstance().font
    private val draft = InventoryButtonDraft(InventoryButtons.buttons)
    private val buttons: List<InventoryButton> get() = draft.buttons
    private val presses = OverlayPresses()
    private var blocked: InventoryButtonsLogic.Box? = null
    private var message: String? = null
    private var confirmingRemoveAll = false
    private var selected: Int? = null
    private var drag: Drag? = null
    private var picker: InventoryButtonIconPicker? = null
    private var occupied: List<ContainerPanelBounds> = emptyList()
    private var fields: List<FieldBox> = emptyList()
    private var loadingFields = false
    private var toolbar = ContainerPanelBounds(0, 0, 0, 0)
    private var inspector: ContainerPanelBounds? = null
    private var iconButton = ContainerPanelBounds(0, 0, 0, 0)
    private var controls: List<Control> = emptyList()

    var screen: AbstractContainerScreen<*>? = null
        private set
    var coversMouse = false
        private set

    fun attach(target: AbstractContainerScreen<*>) {
        screen = target
        drag = null
        picker = null
        fields = Field.entries.map { field ->
            val input = EditBox(font, 0, 0, 0, font.lineHeight, Component.literal(field.label))
            input.setBordered(false)
            input.setHint(Component.literal(field.hint).withColor(UiTheme.muted))
            input.setMaxLength(field.maxLength)
            input.setResponder { text -> if (!loadingFields) edit(field) { field.write(it, text) } }
            FieldBox(field, input)
        }
        Screens.getWidgets(target).addAll(fields.map { it.input })
        loadFields()
        layout(target)

        ScreenMouseEvents.allowMouseClick(target).registerBefore(EDITOR_PHASE, LATER_PHASES, ScreenMouseEvents.AllowMouseClick { _, event -> !presses.press(event.button(), mouseClicked(target, event)) })
        ScreenMouseEvents.allowMouseDrag(target).registerBefore(EDITOR_PHASE, LATER_PHASES, ScreenMouseEvents.AllowMouseDrag { _, event, _, _ -> !presses.owns(event.button()) || !mouseDragged(target, event) })
        ScreenMouseEvents.allowMouseRelease(target).registerBefore(EDITOR_PHASE, LATER_PHASES, ScreenMouseEvents.AllowMouseRelease { _, event ->
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                drag = null
                picker?.release()
            }
            !presses.release(event.button())
        })
        ScreenMouseEvents.allowMouseScroll(target).registerBefore(EDITOR_PHASE, LATER_PHASES, ScreenMouseEvents.AllowMouseScroll { _, _, _, _, vertical ->
            picker?.scroll(vertical)
            false
        })
        ScreenKeyboardEvents.allowKeyPress(target).registerBefore(EDITOR_PHASE, LATER_PHASES, ScreenKeyboardEvents.AllowKeyPress { _, key -> !typed(target, key) })
    }

    fun claimScreen(target: AbstractContainerScreen<*>) {
        occupied = occupiedOverlayBounds(target) + target.menu.slots.filter { it.isActive }.map {
            ContainerPanelBounds(slotScreenX(target, it) - 1, slotScreenY(target, it) - 1, InventoryButtonsLogic.SIZE, InventoryButtonsLogic.SIZE)
        }
        reserveOverlayBounds(target, ContainerPanelBounds(0, 0, target.width, target.height))
    }

    fun render(event: ContainerRenderEvent) {
        val target = event.screen
        val frame = InventoryButtons.frame(target)
        val graphics = event.graphics
        layout(target)
        coversMouse = picker != null || listOfNotNull(toolbar, inspector).any { it.contains(event.mouseX, event.mouseY) }
        graphics.nextStratum()
        for ((index, button) in buttons.withIndex()) {
            val box = InventoryButtonsLogic.box(button, frame)
            InventoryButtons.drawButton(graphics, button, box, box.contains(event.mouseX, event.mouseY), selected = index == selected)
        }
        selected?.let { drawHandles(graphics, InventoryButtonsLogic.box(buttons[it], frame)) }
        blocked?.let { box -> graphics.roundedOutline(box.x, box.y, box.side, box.side, UiTheme.error, RoundedBoxes.CONTROL_RADIUS) }
        drawHint(graphics, target)
        graphics.nextStratum()
        drawPanel(graphics, toolbar)
        inspector?.let { drawInspector(graphics, it, event.mouseX, event.mouseY, event.tickDelta) }
        for (control in controls) drawControl(graphics, control, control.bounds.contains(event.mouseX, event.mouseY))
        picker?.draw(graphics, event.mouseX, event.mouseY, event.tickDelta)
    }

    fun keyPressed(event: KeyPressEvent) {
        val target = screen ?: return
        val key = event.key
        val open = picker
        val typing = InputUtil.hasFocusedTextField(target)
        message = null
        confirmingRemoveAll = false
        when {
            open != null -> when {
                key.isEscape -> closePicker()
                key.isConfirmation -> open.pickFirst()
                typing -> return
            }
            key.hasControlDownWithQuirk() && key.key() == InputConstants.KEY_Z -> step(redo = key.hasShiftDown())
            key.hasControlDownWithQuirk() && key.key() == InputConstants.KEY_Y -> step(redo = true)
            typing && (key.isEscape || key.isConfirmation) -> target.setFocused(null)
            typing && key.key() == InputConstants.KEY_TAB -> {
                val next = fields.indexOfFirst { it.input === target.focused } + if (key.hasShiftDown()) -1 else 1
                target.setFocused(fields[next.mod(fields.size)].input)
            }
            typing -> return
            key.isEscape -> if (selected == null) return else select(null)
            key.key() == InputConstants.KEY_TAB -> if (buttons.isNotEmpty()) {
                select(if (key.hasShiftDown()) (selected ?: 0) - 1 else (selected ?: -1) + 1)
            }
            key.hasControlDownWithQuirk() && key.key() == InputConstants.KEY_D -> duplicate()
            key.key() == InputConstants.KEY_DELETE || key.key() == InputConstants.KEY_BACKSPACE -> selected?.let(::remove)
            nudge(key) -> GsmMod.keyClaims.repeatWhileHeld(key) { nudge(it) }
        }
        event.consumeWithText()
    }

    private fun layout(target: AbstractContainerScreen<*>) {
        val next = mutableListOf<Control>()
        toolbar = layoutToolbar(target, next)
        val index = selected?.takeIf { drag == null }
        val panel = index?.let { inspectorBounds(target, InventoryButtonsLogic.box(buttons[it], InventoryButtons.frame(target))) }
        inspector = panel
        if (panel != null) layoutInspector(panel, buttons[index], next)
        for (box in fields) box.input.visible = panel != null && picker == null
        picker?.layout(target.width, target.height)
        controls = next
    }

    private fun layoutToolbar(target: AbstractContainerScreen<*>, into: MutableList<Control>): ContainerPanelBounds {
        val entries = listOf(
            Triple("Undo", draft.canUndo) { step(redo = false) },
            Triple("Redo", draft.canRedo) { step(redo = true) },
            Triple("Copy Buttons", buttons.any(InventoryButton::runnable), ::copyButtons),
            Triple("Paste Buttons", true) { pasteButtons(target) },
            Triple(REMOVE_ALL, buttons.isNotEmpty(), ::removeAll),
            Triple("Done", true, ::finish),
        )
        val labels = entries.map { it.first }.let { full ->
            if (toolbarWidth(full) <= target.width - 2 * MARGIN) full else full.map { it.substringBefore(' ') }
        }
        val width = toolbarWidth(labels)
        val bounds = ContainerPanelBounds((target.width - width) / 2, MARGIN, width, CONTROL_HEIGHT + 2 * GAP)
        var x = bounds.x + GAP
        entries.forEachIndexed { position, (name, enabled, press) ->
            val control = ContainerPanelBounds(x, bounds.y + GAP, controlWidth(labels[position]), CONTROL_HEIGHT)
            val confirming = confirmingRemoveAll && name == REMOVE_ALL
            into += Control(if (confirming) "Sure?" else labels[position], control, enabled, press)
            x += control.width + GAP
        }
        return bounds
    }

    private fun toolbarWidth(labels: List<String>): Int = labels.sumOf { controlWidth(it) + GAP } + GAP

    private fun controlWidth(label: String): Int = font.width(label) + 2 * TEXT_INSET

    private fun inspectorBounds(target: AbstractContainerScreen<*>, box: InventoryButtonsLogic.Box): ContainerPanelBounds {
        val frame = InventoryButtons.frame(target)
        val onRight = box.x + box.side / 2 <= frame.centerX
        val space = if (onRight) target.width - frame.left - frame.width else frame.left
        val width = (space - 2 * MARGIN).coerceIn(INSPECTOR_MIN_WIDTH, INSPECTOR_MAX_WIDTH)
        val top = toolbar.y + toolbar.height + MARGIN
        return ContainerPanelBounds(
            if (onRight) target.width - MARGIN - width else MARGIN,
            maxOf(top, (target.height - INSPECTOR_HEIGHT) / 2), width, INSPECTOR_HEIGHT,
        )
    }

    private fun layoutInspector(panel: ContainerPanelBounds, button: InventoryButton, into: MutableList<Control>) {
        val left = panel.x + PADDING
        val right = panel.x + panel.width - PADDING
        var y = panel.y + PADDING
        for (box in fields) {
            val width = right - left - if (box.field == Field.ICON) CONTROL_HEIGHT + GAP else 0
            box.bounds = ContainerPanelBounds(left, y + LABEL_HEIGHT, width, CONTROL_HEIGHT)
            box.input.setX(left + TEXT_INSET)
            box.input.setY(box.bounds.y + TEXT_TOP)
            box.input.setWidth(width - 2 * TEXT_INSET)
            if (box.field == Field.ICON) iconButton = ContainerPanelBounds(right - CONTROL_HEIGHT, box.bounds.y, CONTROL_HEIGHT, CONTROL_HEIGHT)
            y += FIELD_HEIGHT
        }
        into += Control("", iconButton) { openPicker() }
        val larger = ContainerPanelBounds(right - CONTROL_HEIGHT, y, CONTROL_HEIGHT, CONTROL_HEIGHT)
        val smaller = larger.copy(x = larger.x - SIZE_VALUE_WIDTH - CONTROL_HEIGHT)
        into += Control("-", smaller, button.side > InventoryButtonsLogic.MIN_SIZE) { resizeBy(-SIZE_STEP) }
        into += Control("+", larger, button.side < InventoryButtonsLogic.MAX_SIZE) { resizeBy(SIZE_STEP) }
        y += CONTROL_HEIGHT + PADDING
        val half = (right - left - GAP) / 2
        into += Control("Duplicate", ContainerPanelBounds(left, y, half, CONTROL_HEIGHT), buttons.size < InventoryButtonsLogic.MAX_BUTTONS, ::duplicate)
        into += Control("Remove", ContainerPanelBounds(right - half, y, half, CONTROL_HEIGHT)) { selected?.let(::remove) }
    }

    private fun drawPanel(graphics: GuiGraphicsExtractor, bounds: ContainerPanelBounds) =
        RoundedBoxes.outlined(graphics, bounds.x, bounds.y, bounds.x + bounds.width, bounds.y + bounds.height, UiTheme.panel, UiTheme.outline)

    private fun drawInspector(graphics: GuiGraphicsExtractor, panel: ContainerPanelBounds, mouseX: Int, mouseY: Int, delta: Float) {
        val button = selected?.let(buttons::getOrNull) ?: return
        drawPanel(graphics, panel)
        for (box in fields) {
            val bounds = box.bounds
            graphics.text(font, box.field.label, bounds.x, bounds.y - LABEL_HEIGHT, UiTheme.secondary, false)
            RoundedBoxes.outlined(graphics, bounds.x, bounds.y, bounds.x + bounds.width, bounds.y + bounds.height, UiTheme.input,
                if (box.input.isFocused) UiTheme.accent else UiTheme.outline, RoundedBoxes.CONTROL_RADIUS)
            box.input.extractRenderState(graphics, mouseX, mouseY, delta)
        }
        val sizeY = fields.last().bounds.let { it.y + it.height } + FIELD_GAP + TEXT_TOP
        graphics.text(font, "Size", panel.x + PADDING, sizeY, UiTheme.secondary, false)
        val value = button.side.toString()
        val valueCenter = panel.x + panel.width - PADDING - CONTROL_HEIGHT - SIZE_VALUE_WIDTH / 2
        graphics.text(font, value, valueCenter - font.width(value) / 2, sizeY, UiTheme.text, false)
    }

    private fun drawControl(graphics: GuiGraphicsExtractor, control: Control, hovered: Boolean) {
        val bounds = control.bounds
        val active = hovered && control.enabled
        RoundedBoxes.outlined(graphics, bounds.x, bounds.y, bounds.x + bounds.width, bounds.y + bounds.height,
            if (active) UiTheme.hover else UiTheme.raised, if (active) UiTheme.edge else UiTheme.outline, RoundedBoxes.CONTROL_RADIUS)
        if (bounds === iconButton) {
            selected?.let(buttons::getOrNull)?.let {
                InventoryButtons.drawIcon(graphics, InventoryButtonIcons.stack(it.icon), bounds.x + 1, bounds.y + 1, CONTROL_HEIGHT - 2)
            }
            if (hovered && picker == null) graphics.setTooltipForNextFrame(font, Component.literal("Pick Icon"), bounds.x, bounds.y)
            return
        }
        val color = if (!control.enabled) UiTheme.muted else if (active) UiTheme.text else UiTheme.secondary
        val label = font.plainSubstrByWidth(control.label, bounds.width - 2)
        graphics.text(font, label, bounds.x + (bounds.width - font.width(label) + 1) / 2, bounds.y + TEXT_TOP, color, false)
    }

    private fun drawHandles(graphics: GuiGraphicsExtractor, box: InventoryButtonsLogic.Box) {
        for (corner in ButtonAnchor.entries) {
            val x = if (corner.right) box.right - HANDLE + 1 else box.x - 1
            val y = if (corner.bottom) box.bottom - HANDLE + 1 else box.y - 1
            graphics.fill(x, y, x + HANDLE, y + HANDLE, UiTheme.accent)
        }
    }

    private fun drawHint(graphics: GuiGraphicsExtractor, target: AbstractContainerScreen<*>) {
        val button = selected?.let(buttons::getOrNull)
        val hint = message ?: when {
            blocked != null -> "that spot is taken"
            button == null && buttons.size >= InventoryButtonsLogic.MAX_BUTTONS -> "button limit reached"
            button == null -> "click empty space to add, drag to move, right click removes, esc cancels"
            !button.runnable -> "type a command, the button stays hidden without one"
            else -> "click an item to use it as the icon, arrows nudge, shift skips snapping"
        }
        val text = font.plainSubstrByWidth(hint, target.width - 2 * (MARGIN + HINT_PADDING))
        val x = (target.width - font.width(text)) / 2
        val y = target.height - MARGIN - HINT_PADDING - font.lineHeight
        graphics.roundedFill(x - HINT_PADDING, y - HINT_PADDING, x + font.width(text) + HINT_PADDING, y + font.lineHeight + HINT_PADDING, HINT_BACKING)
        graphics.text(font, text, x, y, UiTheme.text, false)
    }

    private fun mouseClicked(target: AbstractContainerScreen<*>, event: MouseButtonEvent): Boolean {
        val x = floor(event.x()).toInt()
        val y = floor(event.y()).toInt()
        val left = event.button() == InputConstants.MOUSE_BUTTON_LEFT
        message = null
        blocked = null
        picker?.let { open ->
            if (open.search.isMouseOver(event.x(), event.y())) return false
            when {
                open.overSearch(x, y) -> target.setFocused(open.search)
                !open.contains(x, y) -> closePicker()
                left -> open.click(x, y)
            }
            return true
        }
        val field = fields.firstOrNull { it.input.visible && it.bounds.contains(x, y) }
        if (field != null) {
            if (field.input.isMouseOver(event.x(), event.y())) return false
            target.setFocused(field.input)
            return true
        }
        target.setFocused(null)
        val control = controls.firstOrNull { it.bounds.contains(x, y) }
        val confirming = confirmingRemoveAll
        if (left && control != null && control.enabled) control.press()
        if (confirming) confirmingRemoveAll = false
        if (control != null) return true
        if (toolbar.contains(x, y) || inspector?.contains(x, y) == true) return true
        val hit = InventoryButtonsLogic.hit(buttons, InventoryButtons.frame(target), x, y)
        when (event.button()) {
            InputConstants.MOUSE_BUTTON_RIGHT -> hit?.let(::remove)
            InputConstants.MOUSE_BUTTON_LEFT -> press(target, hit, x, y)
        }
        return true
    }

    private fun press(target: AbstractContainerScreen<*>, hit: Int?, x: Int, y: Int) {
        val frame = InventoryButtons.frame(target)
        val current = selected
        val corner = current?.takeIf { hit == null || hit == it }?.let { InventoryButtonsLogic.corner(InventoryButtonsLogic.box(buttons[it], frame), x, y) }
        if (current != null && corner != null) {
            val box = InventoryButtonsLogic.box(buttons[current], frame)
            drag = Drag(current, corner, x - if (corner.right) box.right else box.x, y - if (corner.bottom) box.bottom else box.y)
            return
        }
        if (hit == null && frame.bounds.contains(x, y)) {
            takeIcon(target, x, y)
            return
        }
        val index = hit ?: addAt(target, x, y)
        select(index)
        if (index == null) return
        val box = InventoryButtonsLogic.box(buttons[index], frame)
        drag = Drag(index, null, x - box.x, y - box.y)
    }

    private fun takeIcon(target: AbstractContainerScreen<*>, x: Int, y: Int) {
        val index = selected ?: return
        val slot = target.menu.slots.firstOrNull {
            it.isActive && it.hasItem() && ContainerPanelBounds(slotScreenX(target, it), slotScreenY(target, it), SLOT, SLOT).contains(x, y)
        } ?: return select(null)
        setIcon(index, InventoryButtonIcons.iconOf(slot.item))
    }

    private fun mouseDragged(target: AbstractContainerScreen<*>, event: MouseButtonEvent): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return true
        picker?.let { open ->
            open.drag(floor(event.y()).toInt())
            return true
        }
        val drag = drag ?: return true
        val x = floor(event.x()).toInt() - drag.offsetX
        val y = floor(event.y()).toInt() - drag.offsetY
        val frame = InventoryButtons.frame(target)
        val current = InventoryButtonsLogic.box(buttons[drag.index], frame)
        val free = event.hasShiftDown()
        val candidates = if (drag.corner != null) {
            val exact = InventoryButtonsLogic.resized(current, drag.corner, x, y)
            val sides = buttons.filterIndexed { index, _ -> index != drag.index }.map { it.side } + InventoryButtonsLogic.SIZE
            if (free) listOf(exact) else listOf(InventoryButtonsLogic.resized(current, drag.corner, x, y, sides), exact)
        } else {
            val exact = current.copy(x = x, y = y)
            if (free) listOf(exact) else listOf(snapped(target, exact, drag.index), exact.copy(x = InventoryButtonsLogic.snap(x), y = InventoryButtonsLogic.snap(y)))
        }
        val next = candidates.firstOrNull { fits(target, it, drag.index) }
        blocked = candidates.first().takeIf { next == null }
        if (next != null) draft.change(drag) { this[drag.index] = InventoryButtonsLogic.placed(this[drag.index], frame, next) }
        return true
    }

    private fun snapped(target: AbstractContainerScreen<*>, box: InventoryButtonsLogic.Box, moving: Int?): InventoryButtonsLogic.Box {
        val frame = InventoryButtons.frame(target)
        val others = buttons.filterIndexed { index, _ -> index != moving }.map { InventoryButtonsLogic.box(it, frame) }
        val slots = target.menu.slots.filter { it.isActive }
        fun span(start: Int, end: Int) = InventoryButtonsLogic.Span(start, end, InventoryButtonsLogic.GAP)
        fun slotSpan(start: Int) = InventoryButtonsLogic.Span(start - 1, start - 1 + InventoryButtonsLogic.SIZE)
        val columns = others.map { span(it.x, it.right) } + span(frame.left, frame.left + frame.width) + slots.map { slotSpan(slotScreenX(target, it)) }
        val rows = others.map { span(it.y, it.bottom) } + span(frame.top, frame.top + frame.height) + slots.map { slotSpan(slotScreenY(target, it)) }
        return box.copy(
            x = InventoryButtonsLogic.snapStart(box.x, box.side, columns.distinct()),
            y = InventoryButtonsLogic.snapStart(box.y, box.side, rows.distinct()),
        )
    }

    private fun typed(target: AbstractContainerScreen<*>, key: KeyEvent): Boolean {
        if (key.isEscape || !InputUtil.hasFocusedTextField(target)) return false
        target.focused?.keyPressed(key)
        return true
    }

    private fun fits(target: AbstractContainerScreen<*>, box: InventoryButtonsLogic.Box, moving: Int?): Boolean {
        val frame = InventoryButtons.frame(target)
        val taken = occupied + toolbar + buttons.mapIndexedNotNull { index, button ->
            if (index == moving) null else InventoryButtonsLogic.box(button, frame).bounds
        }
        return box.onScreen(target.width, target.height) && InventoryButtonsLogic.canPlace(box, frame, taken)
    }

    private fun addAt(target: AbstractContainerScreen<*>, x: Int, y: Int): Int? {
        if (buttons.size >= InventoryButtonsLogic.MAX_BUTTONS) return null
        val half = InventoryButtonsLogic.SIZE / 2
        val exact = InventoryButtonsLogic.Box(InventoryButtonsLogic.snap(x - half), InventoryButtonsLogic.snap(y - half))
        val box = listOf(snapped(target, exact, null), exact).firstOrNull { fits(target, it, null) }
        if (box == null) {
            blocked = exact
            return null
        }
        draft.change { add(InventoryButtonsLogic.placed(InventoryButton(0, 0), InventoryButtons.frame(target), box)) }
        return buttons.lastIndex
    }

    private fun moveTo(index: Int, group: Any?, change: (InventoryButtonsLogic.Box) -> InventoryButtonsLogic.Box) {
        val target = screen ?: return
        val frame = InventoryButtons.frame(target)
        val next = change(InventoryButtonsLogic.box(buttons[index], frame))
        blocked = next.takeUnless { fits(target, it, index) }
        if (blocked == null) draft.change(group) { this[index] = InventoryButtonsLogic.placed(this[index], frame, next) }
    }

    private fun nudge(key: KeyEvent): Boolean {
        val distance = if (key.hasShiftDown()) InventoryButtonsLogic.SIZE else 1
        val (x, y) = when (key.key()) {
            InputConstants.KEY_LEFT -> -distance to 0
            InputConstants.KEY_RIGHT -> distance to 0
            InputConstants.KEY_UP -> 0 to -distance
            InputConstants.KEY_DOWN -> 0 to distance
            else -> return false
        }
        val index = selected ?: return true
        moveTo(index, "nudge" to index) { it.copy(x = it.x + x, y = it.y + y) }
        return true
    }

    private fun resizeBy(change: Int) {
        val index = selected ?: return
        moveTo(index, "resize" to index) { it.copy(side = (it.side + change).coerceIn(InventoryButtonsLogic.MIN_SIZE, InventoryButtonsLogic.MAX_SIZE)) }
    }

    private fun duplicate() {
        val target = screen ?: return
        val index = selected ?: return
        if (buttons.size >= InventoryButtonsLogic.MAX_BUTTONS) return
        val frame = InventoryButtons.frame(target)
        val spot = InventoryButtonsLogic.freeSpot(InventoryButtonsLogic.box(buttons[index], frame)) { fits(target, it, null) }
        if (spot == null) {
            message = "no free spot next to it"
            return
        }
        draft.change { add(InventoryButtonsLogic.placed(this[index], frame, spot)) }
        select(buttons.lastIndex)
    }

    private fun remove(index: Int) {
        draft.change { removeAt(index) }
        select(null)
    }

    private fun removeAll() {
        if (!confirmingRemoveAll) {
            confirmingRemoveAll = true
            return
        }
        draft.change { clear() }
        select(null)
        message = "removed every button, undo brings them back"
    }

    private fun copyButtons() {
        val shared = buttons.filter(InventoryButton::runnable)
        Minecraft.getInstance().keyboardHandler.clipboard = InventoryButtonShare.encode(shared)
        message = "copied ${shared.size} buttons"
    }

    private fun pasteButtons(target: AbstractContainerScreen<*>) {
        val incoming = InventoryButtonShare.decode(Minecraft.getInstance().keyboardHandler.clipboard)
        if (incoming.isEmpty()) {
            message = "no buttons in your clipboard"
            return
        }
        val merged = InventoryButtonsLogic.merge(buttons, incoming, InventoryButtons.frame(target), target.width, target.height)
        draft.change {
            clear()
            addAll(merged.buttons)
        }
        select(null)
        message = "added ${merged.added} buttons" + if (merged.skipped > 0) ", ${merged.skipped} didnt fit" else ""
    }

    private fun step(redo: Boolean) {
        if (if (redo) !draft.redo() else !draft.undo()) return
        blocked = null
        select(selected?.takeIf { it in buttons.indices })
    }

    private fun openPicker() {
        val target = screen ?: return
        val index = selected ?: return
        val open = InventoryButtonIconPicker { icon ->
            setIcon(index, icon)
            closePicker()
        }
        Screens.getWidgets(target).add(open.search)
        picker = open
        layout(target)
        target.setFocused(open.search)
    }

    private fun closePicker() {
        val target = screen ?: return
        val open = picker ?: return
        target.setFocused(null)
        Screens.getWidgets(target).remove(open.search)
        picker = null
        layout(target)
    }

    private fun setIcon(index: Int, icon: String) {
        draft.change { this[index] = this[index].copy(icon = InventoryButtonsLogic.cleanIcon(icon)) }
        loadFields()
    }

    private fun edit(field: Field, change: (InventoryButton) -> InventoryButton) {
        val index = selected ?: return
        draft.change(field to index) { this[index] = change(this[index]) }
    }

    private fun select(index: Int?) {
        drag = null
        selected = index?.takeIf { buttons.isNotEmpty() }?.let { if (it in buttons.indices) it else it.mod(buttons.size) }
        loadFields()
    }

    private fun loadFields() {
        val button = selected?.let(buttons::getOrNull)
        loadingFields = true
        for (box in fields) box.input.value = button?.let(box.field.read).orEmpty()
        loadingFields = false
    }

    private fun finish() {
        val target = screen ?: return
        if (!draft.close(save = true, InventoryButtons::update)) {
            message = "couldnt save buttons, try again"
            return
        }
        Minecraft.getInstance().gui.setScreen(returnTo.takeUnless { it === target })
    }

    private companion object {
        val EDITOR_PHASE: Identifier = Identifier.fromNamespaceAndPath("gsm", "inventory_buttons_editor")
        val LATER_PHASES = listOf(OVERLAY_CONTROLS_PHASE, Event.DEFAULT_PHASE)
        const val REMOVE_ALL = "Remove All"
        const val MARGIN = 4
        const val PADDING = 6
        const val GAP = 3
        const val CONTROL_HEIGHT = 16
        const val TEXT_INSET = 4
        const val TEXT_TOP = 4
        const val LABEL_HEIGHT = 11
        const val FIELD_GAP = 4
        const val FIELD_HEIGHT = LABEL_HEIGHT + CONTROL_HEIGHT + FIELD_GAP
        const val INSPECTOR_MIN_WIDTH = 124
        const val INSPECTOR_MAX_WIDTH = 160
        const val INSPECTOR_HEIGHT = 4 * FIELD_HEIGHT + 2 * CONTROL_HEIGHT + 3 * PADDING
        const val SIZE_VALUE_WIDTH = 24
        const val SIZE_STEP = 2
        const val SLOT = 16
        const val HANDLE = 3
        const val HINT_PADDING = 3
        const val HINT_BACKING = 0xC0000000.toInt()
    }
}
