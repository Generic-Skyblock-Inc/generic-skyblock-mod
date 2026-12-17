package dev.gsm.features.inventory

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.config.ColorSetting
import dev.gsm.features.general.profileviewer.ProfileDraw
import dev.gsm.ui.screen.GsmSkijaScreen
import dev.gsm.ui.screen.MenuCards
import dev.gsm.ui.skija.ColorPickerPopup
import dev.gsm.ui.skija.Direction
import dev.gsm.ui.skija.DropdownPopup
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTextInput
import dev.gsm.ui.skija.UiTheme
import kotlinx.serialization.builtins.serializer
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.core.Registry
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.Registries
import net.minecraft.network.chat.TextColor
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.tags.ItemTags
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.DyedItemColor
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal class ItemCustomizationScreen(
    parent: Screen?,
    private val uuid: String,
    private val stack: ItemStack,
) : GsmSkijaScreen("Customize Item", parent) {
    private enum class Target { NAME_COLOR, DYE, PATTERN, MATERIAL }
    private class ColorEdit(val target: Target, val initial: Int, val setting: ColorSetting, val picker: ColorPickerPopup) {
        var edited = false
    }
    private class Choice(val label: String, val id: Identifier)
    private class Hit(val box: UiRect, val action: (Float) -> Unit)

    private val store = ItemCustomization.store
    private val nameInput = UiTextInput(store[uuid]?.name.orEmpty())
    private val originalName = ProfileDraw.cleanDisplayName(stack.hoverName.string)
    private val dyeable = stack.`is`(ItemTags.CAULDRON_CAN_REMOVE_DYE) || stack.has(DataComponents.DYED_COLOR)
    private val trimmable = stack.`is`(ItemTags.TRIMMABLE_ARMOR) || stack.has(DataComponents.TRIM)
    private val armorSlot = stack.get(DataComponents.EQUIPPABLE)?.slot()?.takeIf { it.type == EquipmentSlot.Type.HUMANOID_ARMOR }
    private val patterns = choices(Registries.TRIM_PATTERN)
    private val materials = choices(Registries.TRIM_MATERIAL)
    private val hits = mutableListOf<Hit>()
    private var colorEdit: ColorEdit? = null
    private var colorAnchor: UiRect? = null
    private var colorBox: UiRect? = null
    private var colorDrag: ((Float, Float) -> Unit)? = null
    private var dropdown: Pair<Target, DropdownPopup>? = null
    private var dropdownAnchor: UiRect? = null
    private var dropdownBox: UiRect? = null
    private var well = UiRect(0f, 0f, 0f, 0f)
    private var nameLine = well
    private var hoverLabel: String? = null

    private val look: ItemLook get() = store[uuid] ?: ItemLook()
    private val worn: Boolean
        get() = armorSlot != null && minecraft.player?.getItemBySlot(armorSlot)?.let(ItemCustomization::uuid) == uuid

    override fun uiScale() = framedMenuScale()

    override fun contentKey(): Any? = store[uuid]

    internal override fun draw(draw: UiDraw, seconds: Float) {
        val screen = UiRect(0f, 0f, uiWidth, uiHeight)
        val controls = sectionHeight(NAME_BODY) + (if (dyeable) SECTION_GAP + sectionHeight(ROW) else 0f) +
            (if (trimmable) SECTION_GAP + sectionHeight(ROW) else 0f)
        val previewHeight = if (worn) WORN_PREVIEW else ITEM_PREVIEW
        val width = minOf(PANEL_WIDTH, screen.w - 24f).coerceAtLeast(0f)
        val height = minOf(HEADER + maxOf(controls, previewHeight) + PAD * 2, screen.h - 24f).coerceAtLeast(0f)
        val panel = UiRect((screen.w - width) / 2, (screen.h - height) / 2, width, height)
        val header = panel.copy(h = HEADER)
        val body = UiRect(panel.x, header.bottom, panel.w, (panel.bottom - header.bottom).coerceAtLeast(0f))
        val preview = UiRect(body.x, body.y, minOf(PREVIEW_WIDTH, body.w * .4f), body.h)

        draw.shadow(panel, UiTheme.frameRadius)
        draw.outlined(panel, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        draw.divider(panel.x, panel.right, header.bottom)
        draw.rule(preview.right, body.y, body.bottom)
        draw.border(panel, UiTheme.outline, UiTheme.frameRadius)

        hits.clear()
        colorAnchor = null
        dropdownAnchor = null
        draw.withHoverSuppressed(colorEdit != null || dropdown != null) {
            drawHeader(draw, header)
            drawPreview(draw, preview)
            drawControls(draw, UiRect(preview.right + PAD, body.y + PAD, (body.right - preview.right - PAD * 2).coerceAtLeast(0f), body.h - PAD * 2))
        }
        drawPopups(draw, screen)
    }

    private fun drawHeader(draw: UiDraw, header: UiRect) {
        val left = header.x + PAD
        val closeBox = MenuCards.closeBox(header)
        draw.close(closeBox)
        press(closeBox) { onClose() }
        var right = closeBox.x - GAP
        if (!look.isEmpty) {
            val reset = smallButton(draw, "Reset All", right, header.cy)
            press(reset) {
                nameInput.replace("")
                change(null)
                store.save()
            }
            right = reset.x - GAP
        }
        MenuCards.title(draw, "Customize Item", originalName, left, header.cy, right - 4f)
    }

    private fun drawPreview(draw: UiDraw, column: UiRect) {
        val inner = column.inset(PAD)
        well = UiRect(inner.x, inner.y, inner.w, (inner.h - NAME_LINE - 6f).coerceAtLeast(0f))
        nameLine = UiRect(inner.x, well.bottom + 6f, inner.w, NAME_LINE)
        draw.outlined(well, UiTheme.input, UiTheme.divider, UiTheme.cardRadius)
    }

    private fun drawControls(draw: UiDraw, area: UiRect) {
        val look = look
        var y = area.y
        sectionLabel(draw, "Name", area, y, look.name != null || look.nameColor != null) {
            nameInput.replace("")
            change(look.copy(name = null, nameColor = null))
        }
        y += LABEL + LABEL_GAP
        val field = UiRect(area.x, y, area.w, ROW)
        nameInput.draw(draw, field, "new name, & codes work", size = FIELD_SIZE)
        press(field) { x ->
            dismissPopups()
            nameInput.focus(x, UiTextInput.content(field, size = FIELD_SIZE), size = FIELD_SIZE)
        }
        y += ROW + 8f
        drawNameColors(draw, UiRect(area.x, y, area.w, SWATCH))
        y += SWATCH + SECTION_GAP

        if (dyeable) {
            sectionLabel(draw, "Dye", area, y, look.dye != null) { change(look.copy(dye = null)) }
            y += LABEL + LABEL_GAP
            val color = look.dye ?: (DyedItemColor.getOrDefault(stack, DyedItemColor.LEATHER_COLOR) and 0xFFFFFF)
            val label = ColorPickerPopup.hex(color, alpha = false)
            val trigger = UiRect(area.x, y, SkijaFonts.measureWidth(label, UiTheme.smallSize, mono = true) + 48f, ROW)
            draw.face(trigger, colorEdit?.target == Target.DYE)
            draw.swatch(UiRect(trigger.x + 8f, trigger.cy - 8f, 16f, 16f), color or OPAQUE)
            draw.text(label, trigger.x + 32f, trigger.cy, if (look.dye != null) UiTheme.text else UiTheme.secondary, UiTheme.smallSize, mono = true)
            if (colorEdit?.target == Target.DYE) colorAnchor = trigger
            press(trigger) { toggleColor(Target.DYE, color) }
            y += ROW + SECTION_GAP
        }

        if (trimmable) {
            val trim = look.trim
            sectionLabel(draw, "Trim", area, y, trim != null) { change(look.copy(trim = null)) }
            y += LABEL + LABEL_GAP
            val half = (area.w - GAP) / 2
            val patternBox = UiRect(area.x, y, half, ROW)
            val materialBox = UiRect(patternBox.right + GAP, y, half, ROW)
            dropdownTrigger(draw, patternBox, Target.PATTERN, "Pattern", label(patterns, trim?.pattern) ?: "None", trim != null)
            dropdownTrigger(draw, materialBox, Target.MATERIAL, "Material", label(materials, trim?.material) ?: "None", trim != null)
        }
    }

    private fun drawNameColors(draw: UiDraw, row: UiRect) {
        val selected = look.nameColor
        val count = LEGACY_COLORS.size + 1
        val size = minOf(SWATCH, (row.w - SWATCH_GAP * (count - 1)) / count).coerceAtLeast(0f)
        var x = row.x
        for ((name, rgb) in LEGACY_COLORS) {
            val box = UiRect(x, row.cy - size / 2, size, size)
            draw.swatch(box, rgb or OPAQUE)
            if (rgb == selected) draw.border(box.inset(-2f), UiTheme.accent, UiTheme.markRadius + 2f)
            else if (draw.hovered(box)) draw.border(box.inset(-2f), UiTheme.edge, UiTheme.markRadius + 2f)
            press(box) {
                change(look.copy(nameColor = if (rgb == look.nameColor) null else rgb))
                store.save()
            }
            if (draw.hovered(box)) hoverLabel = name
            x += size + SWATCH_GAP
        }
        val custom = UiRect(x, row.cy - size / 2, size, size)
        val customColor = selected?.takeIf { color -> LEGACY_COLORS.none { it.second == color } }
        if (customColor != null) {
            draw.swatch(custom, customColor or OPAQUE)
            draw.border(custom.inset(-2f), UiTheme.accent, UiTheme.markRadius + 2f)
        } else {
            draw.outlined(custom, if (draw.hovered(custom)) UiTheme.hover else UiTheme.input, if (draw.hovered(custom)) UiTheme.edge else UiTheme.outline, UiTheme.markRadius)
            draw.icon(UiIcon.PLUS, custom.cx, custom.cy, UiTheme.secondary, size * .5f)
        }
        if (colorEdit?.target == Target.NAME_COLOR) colorAnchor = custom
        press(custom) { toggleColor(Target.NAME_COLOR, selected ?: 0xFFFFFF) }
    }

    private fun sectionLabel(draw: UiDraw, label: String, area: UiRect, y: Float, customized: Boolean, reset: () -> Unit) {
        val cy = y + LABEL / 2
        draw.text(label, area.x, cy, UiTheme.secondary, UiTheme.smallSize, strong = true)
        if (!customized) return
        val width = SkijaFonts.measureWidth("Reset", UiTheme.smallSize) + 12f
        val box = UiRect(area.right - width, y, width, LABEL)
        val over = draw.hovered(box)
        if (over) draw.fill(box, UiTheme.hover, UiTheme.controlRadius)
        draw.centered("Reset", box, if (over) UiTheme.text else UiTheme.muted, UiTheme.smallSize)
        press(box) {
            dismissPopups()
            reset()
            store.save()
        }
    }

    private fun dropdownTrigger(draw: UiDraw, box: UiRect, target: Target, caption: String, value: String, active: Boolean) {
        val open = dropdown?.first == target
        draw.face(box, open)
        val captionWidth = SkijaFonts.measureWidth(caption, UiTheme.smallSize)
        draw.text(caption, box.x + 10f, box.cy, UiTheme.muted, UiTheme.smallSize)
        val valueX = box.x + 10f + captionWidth + 8f
        draw.text(value, valueX, box.cy, if (active) UiTheme.text else UiTheme.secondary, UiTheme.smallSize, box.right - 26f - valueX)
        draw.chevron(box.right - 13f, box.cy, if (open) Direction.UP else Direction.DOWN)
        if (open) dropdownAnchor = box
        press(box) { toggleDropdown(target) }
    }

    private fun drawPopups(draw: UiDraw, screen: UiRect) {
        colorBox = null
        dropdownBox = null
        colorEdit?.let { edit ->
            val anchor = colorAnchor
            if (anchor == null) dismissColor() else colorBox = edit.picker.draw(draw, anchor, screen)
        }
        dropdown?.let { (_, popup) ->
            val anchor = dropdownAnchor
            if (anchor == null) dropdown = null else dropdownBox = popup.draw(draw, anchor, screen, minWidth = anchor.w)
        }
        if (colorEdit == null && dropdown == null) hoverLabel?.let { draw.tooltip(it, screen) }
        hoverLabel = null
    }

    override fun extractOverUi(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, scale: Float) {
        val guiScale = minecraft.window.guiScale.coerceAtLeast(1)
        val guiPerUi = scale / guiScale
        val popups = listOfNotNull(colorBox, dropdownBox)
        if (popups.none { it.intersects(well) } && well.w > 0f && well.h > 0f) {
            val x0 = ceil(well.x * guiPerUi).toInt() + 1
            val y0 = ceil(well.y * guiPerUi).toInt() + 1
            val x1 = floor(well.right * guiPerUi).toInt() - 1
            val y1 = floor(well.bottom * guiPerUi).toInt() - 1
            val player = minecraft.player
            if (worn && player != null) {
                InventoryScreen.extractEntityInInventoryFollowsMouse(
                    graphics, x0, y0, x1, y1, ((y1 - y0) * .4f).roundToInt().coerceAtLeast(8), 0.0625f, mouseX.toFloat(), mouseY.toFloat(), player,
                )
            } else {
                val size = minOf(ICON_SIZE, well.w * .6f, well.h * .6f) * guiPerUi
                val pose = graphics.pose()
                pose.pushMatrix()
                pose.translate(well.cx * guiPerUi, well.cy * guiPerUi)
                pose.scale(size / 16f, size / 16f)
                graphics.item(stack, -8, -8)
                pose.popMatrix()
            }
        }
        if (popups.none { it.intersects(nameLine) } && nameLine.w > 0f) extractName(graphics, guiPerUi, scale)
    }

    private fun extractName(graphics: GuiGraphicsExtractor, guiPerUi: Float, scale: Float) {
        val font = minecraft.font
        val name = ItemCustomization.name(stack) ?: stack.styledHoverName
        val width = nameLine.w * scale
        var pixels = (UiTheme.bodySize * NAME_SCALE * scale / font.lineHeight).roundToInt().coerceAtLeast(1)
        var lines = font.split(name, (width / pixels).toInt().coerceAtLeast(1))
        while (pixels > 1 && (lines.size > 2 || lines.size * font.lineHeight * pixels > nameLine.h * scale)) {
            pixels--
            lines = font.split(name, (width / pixels).toInt().coerceAtLeast(1))
        }
        val factor = pixels * guiPerUi / scale
        val top = nameLine.cy * guiPerUi - lines.size * font.lineHeight * factor / 2
        val pose = graphics.pose()
        graphics.enableScissor(
            floor(nameLine.x * guiPerUi).toInt(), floor(nameLine.y * guiPerUi).toInt(),
            ceil(nameLine.right * guiPerUi).toInt(), ceil(nameLine.bottom * guiPerUi).toInt(),
        )
        lines.forEachIndexed { index, line ->
            pose.pushMatrix()
            pose.translate(nameLine.cx * guiPerUi - font.width(line) * factor / 2, top + index * font.lineHeight * factor)
            pose.scale(factor, factor)
            graphics.text(font, line, 0, 0, -1, true)
            pose.popMatrix()
        }
        graphics.disableScissor()
    }

    private fun smallButton(draw: UiDraw, label: String, right: Float, cy: Float): UiRect {
        val width = SkijaFonts.measureWidth(label, UiTheme.smallSize) + 20f
        val box = UiRect(right - width, cy - SMALL_BUTTON / 2, width, SMALL_BUTTON)
        val over = draw.hovered(box)
        draw.outlined(box, if (over && draw.pressed) UiTheme.pressed else if (over) UiTheme.selected else UiTheme.hover, if (over) UiTheme.edge else UiTheme.outline)
        draw.centered(label, box, if (over) UiTheme.text else UiTheme.secondary, UiTheme.smallSize)
        return box
    }

    private fun press(box: UiRect, action: (Float) -> Unit) {
        hits += Hit(box, action)
    }

    private fun change(next: ItemLook?) {
        store.put(uuid, next)
    }

    private fun changeName() {
        if (nameInput.value.length > ItemNameFormat.MAX_LENGTH) nameInput.replace(ItemNameFormat.clip(nameInput.value))
        change(look.copy(name = nameInput.value.takeIf(String::isNotBlank)))
    }

    private fun toggleColor(target: Target, rgb: Int) {
        val open = colorEdit?.target == target
        dismissPopups()
        if (open) return
        val setting = ColorSetting("item_color", "Color", null, rgb or OPAQUE, Int.serializer(), alpha = false)
        colorEdit = ColorEdit(target, rgb, setting, ColorPickerPopup(setting, ::syncColor))
    }

    private fun syncColor() {
        val edit = colorEdit ?: return
        val rgb = edit.setting.value and 0xFFFFFF
        if (!edit.edited && rgb == edit.initial) return
        edit.edited = true
        when (edit.target) {
            Target.DYE -> change(look.copy(dye = rgb))
            Target.NAME_COLOR -> change(look.copy(nameColor = rgb))
            else -> Unit
        }
    }

    private fun dismissColor() {
        val edit = colorEdit ?: return
        edit.picker.dismiss()
        syncColor()
        colorEdit = null
        colorDrag = null
        store.save()
    }

    private fun toggleDropdown(target: Target) {
        val open = dropdown?.first == target
        dismissPopups()
        if (open) return
        val trim = look.trim
        val options = if (target == Target.PATTERN) listOf(NONE) + patterns.map(Choice::label) else materials.map(Choice::label)
        val current = if (target == Target.PATTERN) label(patterns, trim?.pattern) ?: NONE else label(materials, trim?.material).orEmpty()
        dropdown = target to DropdownPopup(options) { current }
    }

    private fun choose(target: Target, option: String) {
        val trim = look.trim
        val next = when (target) {
            Target.PATTERN -> patterns.firstOrNull { it.label == option }?.let { pattern ->
                ItemTrim(pattern.id.toString(), trim?.material ?: defaultMaterial() ?: return)
            }
            else -> materials.firstOrNull { it.label == option }?.let { material ->
                ItemTrim(trim?.pattern ?: patterns.firstOrNull()?.id?.toString() ?: return, material.id.toString())
            } ?: trim
        }
        change(look.copy(trim = next))
        dropdown = null
        store.save()
    }

    private fun defaultMaterial(): String? =
        (materials.firstOrNull { it.id.path == "quartz" } ?: materials.firstOrNull())?.id?.toString()

    private fun dismissPopups() {
        dropdown = null
        dismissColor()
    }

    private fun blurName() {
        if (!nameInput.active) return
        nameInput.active = false
        changeName()
        store.save()
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
            dismissPopups()
            return false
        }
        val x = toUi(event.x())
        val y = toUi(event.y())
        dropdown?.let { (target, popup) ->
            val option = if (dropdownBox?.contains(x, y) == true) popup.optionAt(x, y) else null
            if (option != null) choose(target, option) else if (dropdownBox?.contains(x, y) != true) dropdown = null
            return true
        }
        colorEdit?.let { edit ->
            if (colorBox?.contains(x, y) == true) {
                edit.picker.click(x, y) { drag ->
                    colorDrag = drag
                    drag(x, y)
                    syncColor()
                }
            } else dismissColor()
            return true
        }
        val hit = hits.lastOrNull { it.box.contains(x, y) }
        if (hit == null || nameInput.active) blurName()
        hit?.action?.invoke(x)
        return true
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        val drag = colorDrag ?: return false
        drag(toUi(event.x()), toUi(event.y()))
        syncColor()
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (colorDrag == null) return false
        colorDrag = null
        return true
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val popup = dropdown?.second ?: return false
        if (dropdownBox?.contains(toUi(x), toUi(y)) == true) popup.scroll(scrollY)
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        dropdown?.let { (target, popup) ->
            when {
                event.isEscape -> dropdown = null
                event.isConfirmation -> choose(target, popup.focusedOption)
                event.key() == InputConstants.KEY_UP -> popup.move(-1)
                event.key() == InputConstants.KEY_DOWN -> popup.move(1)
            }
            return true
        }
        colorEdit?.let { edit ->
            if (edit.picker.editingHex) edit.picker.key(event) else if (event.isEscape || event.isConfirmation) dismissColor()
            return true
        }
        if (!nameInput.active) return super.keyPressed(event)
        when {
            event.isEscape -> onClose()
            event.isConfirmation -> blurName()
            nameInput.key(event) -> changeName()
        }
        return true
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        colorEdit?.let { return it.picker.type(event) }
        if (!nameInput.active || !nameInput.type(event)) return false
        changeName()
        return true
    }

    public override fun canClose(): Boolean {
        dismissPopups()
        blurName()
        return true
    }

    override fun removed() {
        nameInput.active = false
        store.save()
        super.removed()
    }

    private fun <T : Any> choices(registry: ResourceKey<out Registry<T>>): List<Choice> {
        if (!trimmable) return emptyList()
        val access = Minecraft.getInstance().connection?.registryAccess() ?: return emptyList()
        return access.lookupOrThrow(registry).listElementIds().map { it.identifier() }.toList().sortedBy { it.path }.map { Choice(label(it), it) }
    }

    private fun label(choices: List<Choice>, id: String?): String? = id?.let { raw -> choices.firstOrNull { it.id.toString() == raw }?.label }

    private fun sectionHeight(body: Float) = LABEL + LABEL_GAP + body

    private companion object {
        const val OPAQUE = 0xFF000000.toInt()
        const val NONE = "None"
        const val PANEL_WIDTH = 640f
        const val PREVIEW_WIDTH = 220f
        const val HEADER = 52f
        const val PAD = 20f
        const val GAP = 8f
        const val LABEL = 20f
        const val LABEL_GAP = 6f
        const val ROW = 30f
        const val SWATCH = 20f
        const val SWATCH_GAP = 4f
        const val SMALL_BUTTON = 26f
        const val SECTION_GAP = 18f
        const val NAME_BODY = ROW + 8f + SWATCH
        const val NAME_LINE = 40f
        const val ITEM_PREVIEW = 186f
        const val WORN_PREVIEW = 256f
        const val ICON_SIZE = 64f
        const val FIELD_SIZE = 12f
        const val NAME_SCALE = 1.4f

        val LEGACY_COLORS: List<Pair<String, Int>> = ChatFormatting.entries.mapNotNull { formatting ->
            TextColor.fromLegacyFormat(formatting)?.let { color ->
                formatting.name.lowercase(Locale.ROOT).split('_').joinToString(" ") { word -> word.replaceFirstChar { it.titlecase(Locale.ROOT) } } to color.value
            }
        }

        fun label(id: Identifier): String = id.path.split('_', '/').joinToString(" ") { word -> word.replaceFirstChar { it.titlecase(Locale.ROOT) } }
    }
}
