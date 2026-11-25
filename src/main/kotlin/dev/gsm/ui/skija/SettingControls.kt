package dev.gsm.ui.skija

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.config.ActionSetting
import dev.gsm.core.config.ChoiceSetting
import dev.gsm.core.config.HudElementSetting
import dev.gsm.core.config.KeybindSetting
import dev.gsm.core.config.Setting
import dev.gsm.core.config.SettingEntry
import dev.gsm.core.config.SettingKind
import dev.gsm.core.config.SliderSetting
import dev.gsm.util.InputUtil
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import java.util.Locale
import kotlin.math.floor

internal class SettingControls(
    private val save: () -> Unit,
    private val editHud: (HudElementSetting) -> Unit,
    private val selectChoice: (ChoiceSetting<String>) -> Unit = {},
) {
    private data class Hit(val box: UiRect, val setting: SettingEntry, val run: (Float, Float) -> Unit)
    private data class TextEdit(val setting: Setting<String>, val input: UiTextInput)

    private var viewport = UiRect(0f, 0f, 0f, 0f)
    private var screen = viewport
    private val hits = mutableListOf<Hit>()
    private val toggles = mutableMapOf<SettingEntry, Float>()
    private var popupSetting: SettingEntry? = null
    private var popupAnchor: UiRect? = null
    private var popupBox: UiRect? = null
    private var dropdown: DropdownPopup? = null
    private var picker: ColorPickerPopup? = null
    private var textEdit: TextEdit? = null
    private var listening: KeybindSetting? = null
    private var drag: ((Float, Float) -> Unit)? = null
    private var dragged: SettingEntry? = null
    val hasPopup get() = popupSetting != null
    val hasActivePopup get() = hasPopup

    fun begin(viewport: UiRect, screen: UiRect) {
        this.viewport = viewport
        this.screen = screen
        hits.clear()
        popupAnchor = null
        popupBox = null
    }

    fun height(setting: SettingEntry, width: Float): Float {
        if (setting.kind != SettingKind.MULTI_SELECT) return layout(setting, UiRect(0f, 0f, width, 0f)).height
        val choice = setting.choices<Set<String>>()
        val start = SettingRowLayout.labelHeight(setting.description.isNotEmpty())
        val lastOption = optionLayout(choice.options, UiRect(0f, start, width, 0f)).lastOrNull()
        return if (lastOption == null) start else lastOption.second.bottom + 8
    }

    fun row(draw: UiDraw, setting: SettingEntry, box: UiRect, seconds: Float) {
        if (!viewport.intersects(box)) return
        draw.withHoverSuppressed(hasPopup) {
            if (setting.kind == SettingKind.MULTI_SELECT) multiSelect(draw, setting.choices(), box)
            else control(draw, setting, box, seconds)
        }
    }

    private fun control(draw: UiDraw, setting: SettingEntry, box: UiRect, seconds: Float) {
        val layout = layout(setting, box)
        val control = layout.control
        if (setting.kind == SettingKind.TOGGLE && viewport.contains(draw.mouseX, draw.mouseY)) draw.rowHover(rowSurface(box))
        draw.text(setting.name, layout.label.x, layout.nameY, maxWidth = layout.label.w)
        if (setting.description.isNotEmpty()) {
            draw.text(setting.description, layout.label.x, layout.descriptionY, UiTheme.muted, UiTheme.smallSize, layout.label.w)
        }

        when (setting.kind) {
            SettingKind.TOGGLE -> {
                val toggle = setting.typed<Boolean>()
                val target = if (toggle.value) 1f else 0f
                val smoothed = UiAnim.approach(toggles[toggle] ?: target, target, seconds)
                toggles[toggle] = smoothed
                draw.toggle(UiRect(control.x, control.cy - UiTheme.toggleHeight / 2, control.w, UiTheme.toggleHeight), smoothed)
                hit(rowSurface(box), setting) { _, _ -> change(toggle, !toggle.value) }
            }
            SettingKind.SLIDER -> slider(draw, setting as SliderSetting, control)
            SettingKind.DROPDOWN -> {
                val choice = setting.choices<String>()
                popupTrigger(draw, control, setting)
                draw.text(choice.value, control.x + 10, control.cy, maxWidth = (control.w - 32).coerceAtLeast(0f))
                draw.chevron(control.right - 12, control.cy, if (popupSetting === setting) Direction.UP else Direction.DOWN)
            }
            SettingKind.COLOR -> {
                val color = setting.typed<Int>()
                popupTrigger(draw, control, setting)
                draw.swatch(UiRect(control.x + 7, control.cy - 7, 14f, 14f), color.value)
                draw.text(ColorPickerPopup.hex(color.value), control.x + 28, control.cy, UiTheme.secondary, UiTheme.smallSize,
                    (control.w - 36).coerceAtLeast(0f), mono = true)
            }
            SettingKind.KEYBIND -> {
                val binding = setting as KeybindSetting
                val capturing = listening === binding
                draw.button(control, if (capturing) "Press a key" else InputUtil.displayName(binding.value), mono = !capturing,
                    active = capturing)
                hit(control, setting) { _, _ -> listening = binding }
            }
            SettingKind.TEXT -> {
                val entry = setting.typed<String>()
                val input = textEdit?.takeIf { it.setting === entry }?.input
                if (input == null) {
                    draw.field(control, focused = false)
                    draw.text(entry.value, control.x + 10, control.cy, maxWidth = (control.w - 20).coerceAtLeast(0f))
                } else {
                    input.draw(draw, control)
                }
                hit(control, setting) { x, _ ->
                    val edit = textEdit?.takeIf { it.setting === entry } ?: TextEdit(entry, UiTextInput(entry.value))
                    textEdit = edit
                    edit.input.focus(x, UiTextInput.content(control))
                }
            }
            SettingKind.HUD -> {
                draw.button(control, "Edit Position")
                hit(control, setting) { _, _ -> editHud(setting as HudElementSetting) }
            }
            SettingKind.ACTION -> {
                draw.button(control, "Run")
                hit(control, setting) { _, _ ->
                    (setting as ActionSetting).run()
                    save()
                }
            }
            SettingKind.MULTI_SELECT -> error("Multi-select uses a wrapped row")
        }
    }

    fun overlay(draw: UiDraw) {
        if (!hasPopup) return
        val anchor = popupAnchor
        if (anchor == null || !viewport.intersects(anchor)) {
            dismissPopup()
            return
        }
        popupBox = picker?.draw(draw, anchor, screen) ?: dropdown?.draw(draw, anchor, screen)
    }

    fun clickPopup(x: Float, y: Float, button: Int): Boolean {
        if (!hasPopup) return false
        if (popupBox?.contains(x, y) == true) {
            if (button != InputConstants.MOUSE_BUTTON_LEFT) return true
            val colorPicker = picker
            if (colorPicker != null) {
                colorPicker.click(x, y) { action -> beginDrag(x, y, action = action) }
            } else {
                val menu = dropdown ?: return true
                val option = menu.optionAt(x, y) ?: return true
                choose(menu.setting, option)
            }
        } else {
            dismissPopup()
        }
        return true
    }

    fun click(x: Float, y: Float): Boolean {
        val hit = if (viewport.contains(x, y)) hits.lastOrNull { it.box.contains(x, y) } else null
        if (hit?.setting !== textEdit?.setting) commitText()
        listening = null
        hit?.run?.invoke(x, y)
        return hit != null
    }

    fun wheel(x: Float, y: Float, amount: Double): Boolean {
        if (!hasPopup) return false
        if (popupBox?.contains(x, y) == true) dropdown?.scroll(amount)
        return true
    }

    fun drag(x: Float, y: Float): Boolean {
        val action = drag ?: return false
        action(x, y)
        return true
    }

    fun release(): Boolean {
        if (drag == null) return false
        drag = null
        dragged = null
        save()
        return true
    }

    fun key(event: KeyEvent): Boolean {
        listening?.let {
            when {
                event.isEscape -> listening = null
                event.key() == InputConstants.KEY_BACKSPACE || event.key() == InputConstants.KEY_DELETE -> {
                    listening = null
                    change(it, "")
                }
                else -> {
                    val key = InputConstants.getKey(event)
                    if (key != InputConstants.UNKNOWN) {
                        listening = null
                        change(it, key.name)
                    }
                }
            }
            return true
        }
        val colorPicker = picker
        if (colorPicker?.editingHex == true) return colorPicker.key(event)
        if (event.isEscape && hasPopup) {
            dismissPopup()
            return true
        }
        dropdown?.let { popup ->
            when {
                event.isConfirmation -> {
                    choose(popup.setting, popup.focusedOption)
                    return true
                }
                event.key() == InputConstants.KEY_UP -> {
                    popup.move(-1)
                    return true
                }
                event.key() == InputConstants.KEY_DOWN -> {
                    popup.move(1)
                    return true
                }
            }
        }
        val edit = textEdit ?: return false
        if (event.isEscape) {
            edit.input.active = false
            textEdit = null
            return true
        }
        if (event.isConfirmation || event.key() == InputConstants.KEY_TAB) {
            commitText()
            return true
        }
        return edit.input.key(event)
    }

    fun type(event: CharacterEvent): Boolean =
        picker?.type(event) == true || textEdit?.input?.type(event) == true

    fun finish() {
        dismissPopup()
        commitText()
        listening = null
        release()
    }

    private fun multiSelect(draw: UiDraw, choice: ChoiceSetting<Set<String>>, box: UiRect) {
        draw.text(choice.name, box.x, box.y + 14, maxWidth = box.w)
        if (choice.description.isNotEmpty()) {
            draw.text(choice.description, box.x, box.y + 31, UiTheme.muted, UiTheme.smallSize, box.w)
        }
        val area = UiRect(box.x, box.y + SettingRowLayout.labelHeight(choice.description.isNotEmpty()), box.w, 0f)
        for ((label, cell) in optionLayout(choice.options, area)) {
            val active = label in choice.value
            val over = draw.hovered(cell)
            draw.checkbox(UiRect(cell.x, cell.cy - 8, 16f, 16f), active)
            draw.text(label, cell.x + 24, cell.cy, if (active || over) UiTheme.text else UiTheme.secondary, maxWidth = (cell.w - 24).coerceAtLeast(0f))
            hit(cell, choice) { _, _ ->
                val next = if (active) choice.value - label else choice.value + label
                change(choice, next)
            }
        }
    }

    private fun slider(draw: UiDraw, setting: SliderSetting, box: UiRect) {
        val min = setting.range.start
        val span = setting.range.endInclusive - min
        val bar = box.copy(w = (box.w - 43).coerceAtLeast(0f))
        val amount = if (span == 0.0) 0f else ((setting.value - min) / span).toFloat()
        draw.slider(bar, amount, active = dragged === setting)
        val integerRange = floor(min) == min && floor(setting.range.endInclusive) == setting.range.endInclusive &&
            floor(setting.defaultValue) == setting.defaultValue && span >= 4
        val label = if (integerRange) String.format(Locale.ROOT, "%.0f", setting.value)
            else String.format(Locale.ROOT, "%.2f", setting.value).trimEnd('0').trimEnd('.')
        draw.centered(label, UiRect(bar.right, box.y, box.w - bar.w, box.h), UiTheme.text, UiTheme.smallSize, mono = true)
        hit(UiRect(bar.x, bar.cy - 8f, bar.w, 16f), setting) { x, y ->
            beginDrag(x, y, setting) { px, _ ->
                val fraction = ((px - bar.x - UiDraw.SLIDER_INSET) / (bar.w - UiDraw.SLIDER_INSET * 2).coerceAtLeast(1f)).coerceIn(0f, 1f)
                val value = min + fraction * span
                setting.value = if (integerRange) kotlin.math.round(value) else value
            }
        }
    }

    private fun hit(box: UiRect, setting: SettingEntry, run: (Float, Float) -> Unit) {
        if (viewport.intersects(box)) hits += Hit(box, setting, run)
    }

    private fun popupTrigger(draw: UiDraw, box: UiRect, setting: SettingEntry) {
        val open = popupSetting === setting
        if (open) popupAnchor = box
        draw.face(box, active = open)
        hit(box, setting) { _, _ ->
            dismissPopup()
            popupSetting = setting
            if (setting.kind == SettingKind.COLOR) {
                picker = ColorPickerPopup(setting.typed(), save)
            } else {
                dropdown = DropdownPopup(setting.choices())
            }
        }
    }

    private fun layout(setting: SettingEntry, box: UiRect) = SettingRowLayout.measure(
        box, SettingRowLayout.controlSize(setting.kind), SkijaFonts.measureWidth(setting.name, UiTheme.bodySize),
        setting.description.isNotEmpty(),
    )

    private fun optionLayout(options: List<String>, area: UiRect): List<Pair<String, UiRect>> {
        if (options.isEmpty()) return emptyList()
        val widest = options.maxOf { SkijaFonts.measureWidth(it, UiTheme.bodySize) } + 24
        val columns = (area.w / (widest + 20)).toInt().coerceIn(1, options.size)
        val cellWidth = minOf(widest + 20, area.w)
        return options.mapIndexed { index, option ->
            option to UiRect(area.x + index % columns * cellWidth, area.y + index / columns * 26f, cellWidth - 8, 24f)
        }
    }

    private fun dismissPopup() {
        picker?.let {
            release()
            it.dismiss()
        }
        popupSetting = null
        popupAnchor = null
        popupBox = null
        picker = null
        dropdown = null
    }

    private fun commitText() {
        val edit = textEdit ?: return
        textEdit = null
        edit.input.active = false
        change(edit.setting, edit.input.value)
    }

    private fun beginDrag(x: Float, y: Float, owner: SettingEntry? = null, action: (Float, Float) -> Unit) {
        release()
        dragged = owner
        drag = action
        action(x, y)
    }

    private fun <T> change(setting: Setting<T>, value: T) {
        if (setting.value == value) return
        setting.value = value
        save()
    }

    private fun choose(setting: ChoiceSetting<String>, option: String) {
        change(setting, option)
        dismissPopup()
        selectChoice(setting)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> SettingEntry.typed(): Setting<T> = this as Setting<T>

    @Suppress("UNCHECKED_CAST")
    private fun <T> SettingEntry.choices(): ChoiceSetting<T> = this as ChoiceSetting<T>

    companion object {
        fun rowSurface(box: UiRect) = UiRect(box.x - 8, box.y + 1, box.w + 16, box.h - 1)
    }
}

internal data class ControlSize(val preferred: Float, val minimum: Float)

internal data class SettingRowLayout(
    val label: UiRect,
    val control: UiRect,
    val stacked: Boolean,
    val nameY: Float,
    val descriptionY: Float,
    val height: Float,
) {
    companion object {
        const val LABEL_GAP = 12f

        fun labelHeight(hasDescription: Boolean) = if (hasDescription) 44f else 28f

        fun controlSize(kind: SettingKind) = when (kind) {
            SettingKind.TOGGLE -> ControlSize(UiTheme.toggleWidth, UiTheme.toggleWidth)
            SettingKind.KEYBIND, SettingKind.HUD -> ControlSize(100f, 74f)
            SettingKind.ACTION -> ControlSize(62f, 42f)
            SettingKind.COLOR -> ControlSize(116f, 90f)
            else -> ControlSize(168f, 76f)
        }

        fun measure(box: UiRect, size: ControlSize, nameWidth: Float, hasDescription: Boolean): SettingRowLayout {
            val width = box.w.coerceAtLeast(0f)
            val remaining = width - nameWidth - LABEL_GAP
            val controlHeight = UiTheme.controlHeight
            if (remaining < size.minimum) {
                val top = labelHeight(hasDescription)
                val nameY = box.y + 14
                return SettingRowLayout(
                    label = UiRect(box.x, box.y, width, top),
                    control = UiRect(box.x, box.y + top, minOf(size.preferred, width), controlHeight),
                    stacked = true,
                    nameY = nameY,
                    descriptionY = nameY + 17,
                    height = top + controlHeight + 8,
                )
            }
            val height = if (hasDescription) 52f else 40f
            val rowHeight = if (box.h > 0) box.h else height
            val cy = box.y + rowHeight / 2
            val controlWidth = minOf(size.preferred, maxOf(size.minimum, width * .57f), remaining)
            val control = UiRect(box.x + width - controlWidth, cy - controlHeight / 2, controlWidth, controlHeight)
            val nameY = if (hasDescription) cy - 8.5f else cy
            return SettingRowLayout(
                label = UiRect(box.x, box.y, (control.x - box.x - LABEL_GAP).coerceAtLeast(0f), rowHeight),
                control = control,
                stacked = false,
                nameY = nameY,
                descriptionY = nameY + 17,
                height = height,
            )
        }
    }
}

internal fun popupBounds(anchor: UiRect, screen: UiRect, width: Float, height: Float): UiRect {
    val w = minOf(width, (screen.w - 12).coerceAtLeast(1f))
    val h = minOf(height, (screen.h - 12).coerceAtLeast(1f))
    val left = screen.x + 6
    val top = screen.y + 6
    val x = (anchor.right - w).coerceIn(left, (screen.right - w - 6).coerceAtLeast(left))
    val below = anchor.bottom + 4
    val y = if (anchor.bottom + h + 4 <= screen.bottom - 6) below else anchor.y - h - 4
    return UiRect(x, y.coerceIn(top, (screen.bottom - h - 6).coerceAtLeast(top)), w, h)
}
