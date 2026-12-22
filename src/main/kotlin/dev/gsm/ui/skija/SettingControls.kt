package dev.gsm.ui.skija

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.config.ActionSetting
import dev.gsm.core.config.ChoiceSetting
import dev.gsm.core.config.ColorSetting
import dev.gsm.core.config.HudElementSetting
import dev.gsm.core.config.KeybindSetting
import dev.gsm.core.config.Setting
import dev.gsm.core.config.SettingEntry
import dev.gsm.core.config.SettingKind
import dev.gsm.core.config.SliderSetting
import dev.gsm.util.InputUtil
import dev.gsm.util.SkyBlockCalculator
import io.github.humbleui.skija.PaintStrokeCap
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonInfo
import net.minecraft.util.ARGB
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.round

internal class SettingControls(
    private val save: () -> Unit,
    private val editHud: (HudElementSetting) -> Unit,
) {
    private data class Hit(val box: UiRect, val setting: SettingEntry, val run: (Float, Float) -> Unit)
    private data class TextEdit(val setting: SettingEntry, val input: UiTextInput, val commit: (String) -> Unit)
    private data class Drag(val update: (Float, Float) -> Unit, val changed: () -> Boolean)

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
    private var drag: Drag? = null
    private var dragged: SettingEntry? = null
    val hasPopup get() = popupSetting != null
    val dragging get() = drag != null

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
            draw.text(setting.description.lowercase().trimEnd('.'), layout.label.x, layout.descriptionY, UiTheme.muted, UiTheme.smallSize, layout.label.w)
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
            SettingKind.SLIDER -> (setting as SliderSetting).let { if (it.stepper) stepper(draw, it, control) else slider(draw, it, control) }
            SettingKind.DROPDOWN -> {
                val choice = setting.choices<String>()
                popupTrigger(draw, control, setting)
                draw.text(settingOptionLabel(choice.value), control.x + 10, control.cy, maxWidth = (control.w - 32).coerceAtLeast(0f))
                draw.chevron(control.right - 12, control.cy, if (popupSetting === setting) Direction.UP else Direction.DOWN)
            }
            SettingKind.COLOR -> {
                val color = setting.typed<Int>()
                val alpha = (setting as? ColorSetting)?.alpha ?: true
                popupTrigger(draw, control, setting)
                draw.swatch(UiRect(control.x + 8, control.cy - 7, 14f, 14f), if (alpha) color.value else ARGB.opaque(color.value), 7f)
                draw.text(ColorPickerPopup.hex(color.value, alpha), control.x + 30, control.cy, UiTheme.text, UiTheme.smallSize,
                    (control.w - 54).coerceAtLeast(0f), mono = true)
                draw.chevron(control.right - 12, control.cy, if (popupSetting === setting) Direction.UP else Direction.DOWN)
            }
            SettingKind.KEYBIND -> {
                val binding = setting as KeybindSetting
                val capturing = listening === binding
                draw.button(control, if (capturing) "Press a Key" else InputUtil.displayName(binding.value), mono = !capturing,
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
                    val edit = textEdit?.takeIf { it.setting === entry } ?: TextEdit(entry, UiTextInput(entry.value)) { change(entry, it) }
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
        textEdit?.let { edit -> if (hits.none { it.setting === edit.setting }) commitText() }
        listening?.let { binding -> if (hits.none { it.setting === binding }) listening = null }
        dragged?.let { setting -> if (hits.none { it.setting === setting }) release() }
        if (!hasPopup) return
        val anchor = popupAnchor
        if (anchor == null || !viewport.intersects(anchor)) {
            dismissPopup()
            return
        }
        val top = maxOf(anchor.y, viewport.y)
        val visibleAnchor = anchor.copy(y = top, h = minOf(anchor.bottom, viewport.bottom) - top)
        popupBox = picker?.draw(draw, visibleAnchor, screen) ?: dropdown?.draw(draw, visibleAnchor, screen)
    }

    fun captureMouse(info: MouseButtonInfo): Boolean {
        if (listening == null) return false
        return key(InputUtil.mouseKey(info) ?: return false)
    }

    fun clickPopup(x: Float, y: Float, button: Int): Boolean {
        if (button != InputConstants.MOUSE_BUTTON_LEFT && listening != null) return true
        if (!hasPopup) return false
        if (popupBox?.contains(x, y) == true) {
            if (button != InputConstants.MOUSE_BUTTON_LEFT) return true
            val colorPicker = picker
            if (colorPicker != null) {
                colorPicker.click(x, y) { action ->
                    val original = colorPicker.color
                    beginDrag(x, y, changed = { colorPicker.color != original }, action = action)
                }
            } else {
                val menu = dropdown ?: return true
                val option = menu.optionAt(x, y) ?: return true
                choose(checkNotNull(popupSetting).choices(), option)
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
        val capture = drag ?: return false
        capture.update(x, y)
        return true
    }

    fun release(): Boolean {
        val capture = drag ?: return false
        drag = null
        dragged = null
        if (capture.changed()) save()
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
                    val key = InputUtil.input(event)
                    if (key != InputConstants.UNKNOWN) {
                        listening = null
                        change(it, key.name)
                    }
                }
            }
            return true
        }
        val colorPicker = picker
        if (colorPicker?.editingHex == true) {
            colorPicker.key(event)
            return true
        }
        if (event.isEscape && hasPopup) {
            dismissPopup()
            return true
        }
        dropdown?.let { popup ->
            when {
                event.isConfirmation -> {
                    choose(checkNotNull(popupSetting).choices(), popup.focusedOption)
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
        if (hasPopup) return true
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
        edit.input.key(event)
        return true
    }

    fun type(event: CharacterEvent): Boolean {
        if (hasPopup) {
            picker?.type(event)
            return true
        }
        if (listening != null) return true
        val edit = textEdit ?: return false
        edit.input.type(event)
        return true
    }

    fun finish() {
        dismissPopup()
        commitText()
        listening = null
        release()
    }

    private fun multiSelect(draw: UiDraw, choice: ChoiceSetting<Set<String>>, box: UiRect) {
        draw.text(choice.name, box.x, box.y + 14, maxWidth = box.w)
        if (choice.description.isNotEmpty()) {
            draw.text(choice.description.lowercase().trimEnd('.'), box.x, box.y + 31, UiTheme.muted, UiTheme.smallSize, box.w)
        }
        val area = UiRect(box.x, box.y + SettingRowLayout.labelHeight(choice.description.isNotEmpty()), box.w, 0f)
        for ((label, cell) in optionLayout(choice.options, area)) {
            val active = label in choice.value
            val over = draw.hovered(cell)
            draw.checkbox(UiRect(cell.x, cell.cy - 8, 16f, 16f), active)
            draw.text(settingOptionLabel(label), cell.x + 24, cell.cy, if (active || over) UiTheme.text else UiTheme.secondary, maxWidth = (cell.w - 24).coerceAtLeast(0f))
            hit(cell, choice) { _, _ ->
                val next = if (active) choice.value - label else choice.value + label
                change(choice, next)
            }
        }
    }

    private fun slider(draw: UiDraw, setting: SliderSetting, box: UiRect) {
        val min = setting.range.start
        val max = setting.range.endInclusive
        val span = max - min
        val integerRange = floor(min) == min && floor(max) == max &&
            floor(setting.defaultValue) == setting.defaultValue && span >= 4
        fun label(value: Double): String = when {
            abs(value) >= 1e12 || (span > 0.0 && span < 0.01) -> String.format(Locale.ROOT, "%.3g", value)
            integerRange -> String.format(Locale.ROOT, "%.0f", value)
            else -> String.format(Locale.ROOT, "%.2f", value).trimEnd('0').trimEnd('.')
        }
        val label = label(setting.value)
        val readoutWidth = listOf(label(min), label(max), label).maxOf {
            SkijaFonts.measureWidth(it, UiTheme.smallSize, mono = true) + 8f
        }
        val bar = box.copy(w = box.w - readoutWidth.coerceIn(minOf(43f, box.w), box.w))
        val track = draw.sliderTrack(bar)
        val amount = when {
            span == 0.0 -> 0.0
            span.isFinite() -> (setting.value - min) / span
            else -> (setting.value / 2 - min / 2) / (max / 2 - min / 2)
        }
        draw.slider(bar, amount.toFloat(), active = dragged === setting)
        val readout = UiRect(bar.right + 4f, box.cy - 11f, (box.w - bar.w - 4f).coerceAtLeast(0f), 22f)
        val input = textEdit?.takeIf { it.setting === setting }?.input
        if (input != null) {
            input.draw(draw, readout, mono = true, size = UiTheme.smallSize)
        } else {
            if (span != 0.0 && draw.hovered(readout)) draw.outlined(readout, UiTheme.input, UiTheme.outline)
            draw.centered(label, readout, UiTheme.text, UiTheme.smallSize, mono = true)
        }
        if (track.w <= 0f || span == 0.0) return
        hit(readout, setting) { x, _ ->
            if (input != null) {
                input.focus(x, UiTextInput.content(readout, mono = true, size = UiTheme.smallSize), mono = true, size = UiTheme.smallSize)
                return@hit
            }
            val edit = TextEdit(setting, UiTextInput(label)) { text ->
                typedSliderValue(text, integerRange)?.let { change(setting, it) }
            }
            edit.input.selectAll()
            textEdit = edit
        }
        hit(UiRect(bar.x, bar.cy - 8f, bar.w, 16f), setting) { x, y ->
            commitText()
            val original = setting.value
            beginDrag(x, y, setting, changed = { setting.value != original }) { px, _ ->
                val fraction = ((px - track.x) / track.w).coerceIn(0f, 1f).toDouble()
                val value = min * (1.0 - fraction) + max * fraction
                setting.value = when {
                    fraction == 0.0 || fraction == 1.0 -> value
                    integerRange -> round(value)
                    span >= 0.01 && abs(value) < 1e12 -> round(value * 100) / 100
                    else -> value
                }
            }
        }
    }

    private fun stepper(draw: UiDraw, setting: SliderSetting, box: UiRect) {
        val size = STEP_BUTTON
        val minus = UiRect(box.x, box.cy - size / 2, size, size)
        val plus = UiRect(box.right - size, minus.y, size, size)
        val readout = UiRect(minus.right + 8, minus.y, (plus.x - minus.right - 16).coerceAtLeast(0f), size)
        draw.outlined(readout, UiTheme.input, UiTheme.outline)
        val label = setting.format?.invoke(setting.value) ?: String.format(Locale.ROOT, "%.2f", setting.value).trimEnd('0').trimEnd('.')
        draw.centered(label, readout, UiTheme.text, UiTheme.smallSize, mono = true)
        stepButton(draw, minus, setting, -1)
        stepButton(draw, plus, setting, 1)
    }

    private fun stepButton(draw: UiDraw, box: UiRect, setting: SliderSetting, direction: Int) {
        val next = setting.value + setting.step * direction
        val enabled = if (direction < 0) setting.value > setting.range.start else setting.value < setting.range.endInclusive
        val over = enabled && draw.hovered(box)
        val fill = if (over && draw.pressed) UiTheme.pressed else if (over) UiTheme.selected else UiTheme.hover
        draw.outlined(box, if (enabled) fill else UiTheme.input, if (over) UiTheme.edge else UiTheme.outline, box.h / 2)
        val color = if (!enabled) UiTheme.muted else if (over) UiTheme.text else UiTheme.secondary
        draw.line(box.cx - 4f, box.cy, box.cx + 4f, box.cy, color, 1.5f, PaintStrokeCap.ROUND)
        if (direction > 0) draw.line(box.cx, box.cy - 4f, box.cx, box.cy + 4f, color, 1.5f, PaintStrokeCap.ROUND)
        if (enabled) hit(box, setting) { _, _ -> change(setting, next) }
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
        box, if ((setting as? SliderSetting)?.stepper == true) STEPPER_SIZE else SettingRowLayout.controlSize(setting.kind), SkijaFonts.measureWidth(setting.name, UiTheme.bodySize),
        setting.description.isNotEmpty(),
    )

    private fun optionLayout(options: List<String>, area: UiRect): List<Pair<String, UiRect>> {
        if (options.isEmpty()) return emptyList()
        val widest = options.maxOf { SkijaFonts.measureWidth(settingOptionLabel(it), UiTheme.bodySize) } + 24
        val columns = (area.w / (widest + 20)).toInt().coerceIn(1, options.size)
        val cellWidth = minOf(widest + 20, area.w)
        return options.mapIndexed { index, option ->
            option to UiRect(area.x + index % columns * cellWidth, area.y + index / columns * 26f, (cellWidth - 8).coerceAtLeast(0f), 24f)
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
        edit.commit(edit.input.value)
    }

    private fun beginDrag(x: Float, y: Float, owner: SettingEntry? = null, changed: () -> Boolean, action: (Float, Float) -> Unit) {
        release()
        dragged = owner
        drag = Drag(action, changed)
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
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> SettingEntry.typed(): Setting<T> = this as Setting<T>

    @Suppress("UNCHECKED_CAST")
    private fun <T> SettingEntry.choices(): ChoiceSetting<T> = this as ChoiceSetting<T>

    companion object {
        fun rowSurface(box: UiRect) = UiRect(box.x - 8, box.y + 1, box.w + 16, box.h - 1)
        private val STEPPER_SIZE = ControlSize(124f, 108f)
        private const val STEP_BUTTON = 24f
    }
}

internal data class ControlSize(val preferred: Float, val minimum: Float)

private val enumOption = Regex("[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+")
private val minorWords = setOf("a", "an", "and", "at", "by", "for", "from", "in", "of", "on", "or", "per", "the", "to", "with")
private val optionAcronyms = mapOf(
    "ah" to "AH",
    "aote" to "AOTE",
    "aotv" to "AOTV",
    "api" to "API",
    "bin" to "BIN",
    "co-op" to "Co-op",
    "coop" to "Co-op",
    "fps" to "FPS",
    "gsm" to "GSM",
    "hotm" to "HOTM",
    "hud" to "HUD",
    "huds" to "HUDs",
    "irl" to "IRL",
    "mvp" to "MVP",
    "npc" to "NPC",
    "npcs" to "NPCs",
    "pb" to "PB",
    "pbs" to "PBs",
    "qol" to "QoL",
    "rgb" to "RGB",
    "rng" to "RNG",
    "skyblock" to "SkyBlock",
    "tnt" to "TNT",
    "tps" to "TPS",
    "uuid" to "UUID",
    "vip" to "VIP",
    "xp" to "XP",
)

internal fun typedSliderValue(text: String, wholeNumbers: Boolean): Double? {
    val value = SkyBlockCalculator.evaluate(text).getOrNull()?.takeIf { it.isFinite() } ?: return null
    return if (wholeNumbers) round(value) else value
}

internal fun settingOptionLabel(option: String): String {
    if (option.isEmpty()) return option
    val fromEnum = enumOption.matches(option)
    if (!fromEnum && '_' in option) return option
    val raw = if (fromEnum) option.replace('_', ' ') else option
    val words = raw.split(' ')
    return words.mapIndexed { index, word ->
        formatOptionWord(word, isEdge = index == 0 || index == words.lastIndex, fromEnum = fromEnum)
    }.joinToString(" ")
}

private fun formatOptionWord(word: String, isEdge: Boolean, fromEnum: Boolean): String {
    if (word.isEmpty()) return word
    val start = word.indexOfFirst { it.isLetterOrDigit() }
    if (start < 0) return word
    val end = word.indexOfLast { it.isLetterOrDigit() } + 1
    val prefix = word.substring(0, start)
    val core = word.substring(start, end)
    val suffix = word.substring(end)
    return prefix + formatOptionCore(core, isEdge, fromEnum) + suffix
}

private fun formatOptionCore(core: String, isEdge: Boolean, fromEnum: Boolean): String {
    val lower = core.lowercase(Locale.ROOT)
    optionAcronyms[lower]?.let { return it }
    if (core[0].isDigit()) return if (fromEnum) lower else core
    if (!isEdge && lower in minorWords) return lower
    if ('-' in core) {
        val parts = core.split('-')
        return parts.mapIndexed { index, part ->
            formatOptionCore(part, isEdge = index == 0 || index == parts.lastIndex, fromEnum = fromEnum)
        }.joinToString("-")
    }
    if (!fromEnum && (core[0].isUpperCase() && core.any { it.isLowerCase() } || core.all { it.isUpperCase() || it.isDigit() })) return core
    return lower.replaceFirstChar { it.uppercaseChar() }
}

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
            SettingKind.COLOR -> ControlSize(128f, 100f)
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
    val margin = minOf(6f, screen.w / 4, screen.h / 4).coerceAtLeast(0f)
    val area = screen.inset(margin)
    val w = width.coerceIn(0f, area.w)
    val h = height.coerceIn(0f, area.h)
    val x = (anchor.right - w).coerceIn(area.x, maxOf(area.x, area.right - w))
    val below = anchor.bottom + 4
    val above = anchor.y - 4
    val y = when {
        below + h <= area.bottom -> below
        above - h >= area.y -> above - h
        area.bottom - below >= above - area.y -> below
        else -> above - h
    }
    return UiRect(x, y.coerceIn(area.y, maxOf(area.y, area.bottom - h)), w, h)
}
