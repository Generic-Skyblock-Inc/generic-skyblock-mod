package dev.gsm.features.settings

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.ui.screen.GsmSkijaScreen
import dev.gsm.ui.screen.MenuCards
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTextInput
import dev.gsm.ui.skija.UiTheme
import io.github.humbleui.skija.PaintStrokeCap
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent

internal class ConfigProfilesScreen(
    parent: Screen?, private val profiles: ConfigProfiles = ConfigTransfer.profiles,
) : GsmSkijaScreen("Config Profiles", parent) {
    private class Hit(val box: UiRect, val run: (Float) -> Unit)

    private var rows = emptyList<ConfigProfile>()
    private val newName = UiTextInput()
    private val rename = UiTextInput()
    private var renaming: String? = null
    private var deleting: String? = null
    private var status: Pair<String, Boolean>? = null
    private var tooltip: String? = null
    private val scroll = UiScroll()
    private val pinnedHits = mutableListOf<Hit>()
    private val listHits = mutableListOf<Hit>()
    private var viewport = UiRect(0f, 0f, 0f, 0f)

    init {
        refresh()
    }

    override fun uiScale() = framedMenuScale()

    override fun init() {
        super.init()
        newName.active = renaming == null
    }

    internal override fun draw(draw: UiDraw, seconds: Float) = draw(draw, seconds, UiRect(0f, 0f, uiWidth, uiHeight))

    internal fun draw(draw: UiDraw, seconds: Float, screen: UiRect) {
        val listHeight = rows.size.coerceIn(MIN_ROWS, MAX_ROWS) * ROW_STEP - ROW_GAP
        val width = minOf(FRAME_WIDTH, screen.w - 12f).coerceAtLeast(0f)
        val height = minOf(HEADER_HEIGHT + TOP_HEIGHT + listHeight + PAD, screen.h - 12f).coerceAtLeast(0f)
        val frame = UiRect(screen.cx - width / 2f, screen.cy - height / 2f, width, height)
        val header = frame.copy(h = HEADER_HEIGHT)

        draw.shadow(frame, UiTheme.frameRadius)
        draw.outlined(frame, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        draw.divider(frame.x, frame.right, header.bottom)
        draw.border(frame, UiTheme.outline, UiTheme.frameRadius)

        pinnedHits.clear()
        listHits.clear()
        tooltip = null
        val closeBox = MenuCards.closeBox(header)
        draw.close(closeBox)
        pinnedHits += Hit(closeBox) { onClose() }
        draw.title("Config Profiles", frame.x + PAD, header.cy, (closeBox.x - 10f - frame.x - PAD).coerceAtLeast(0f))

        val left = frame.x + PAD
        val innerWidth = (frame.w - PAD * 2).coerceAtLeast(0f)
        drawNew(draw, UiRect(left, header.bottom + 12f, innerWidth, UiTheme.controlHeight))
        drawNote(draw, left, header.bottom + 12f + UiTheme.controlHeight + 14f, innerWidth)

        val top = header.bottom + TOP_HEIGHT
        viewport = UiRect(frame.x, top, frame.w, (frame.bottom - PAD - top).coerceAtLeast(0f))
        val origin = top - scroll.layout(viewport, rows.size * ROW_STEP - ROW_GAP, seconds)
        draw.clipped(viewport) {
            if (rows.isEmpty()) draw.centered("no profiles yet", viewport, UiTheme.muted)
            rows.forEachIndexed { index, profile ->
                val row = UiRect(left, origin + index * ROW_STEP, innerWidth, ROW_HEIGHT)
                if (viewport.intersects(row)) drawRow(draw, profile, row)
            }
        }
        scroll.draw(draw)
        tooltip?.let { draw.tooltip(it, screen) }
    }

    private fun drawNew(draw: UiDraw, area: UiRect) {
        val save = UiRect(area.right - SAVE_WIDTH, area.y, SAVE_WIDTH, area.h)
        val field = area.copy(w = (save.x - 8f - area.x).coerceAtLeast(0f))
        newName.draw(draw, field, "new profile name")
        draw.primaryButton(save, "Save Current")
        pinnedHits += Hit(field) { x ->
            stopEditing()
            newName.focus(x, UiTextInput.content(field))
        }
        pinnedHits += Hit(save) { create() }
    }

    private fun drawNote(draw: UiDraw, left: Float, cy: Float, width: Float) {
        val result = status
        val note = when {
            result != null -> result.first
            rows.isNotEmpty() && rows.none { it.id == profiles.activeId } -> "your current settings arent saved in a profile"
            else -> "aliases, waypoints and other saved setups stay shared"
        }
        draw.text(note, left + 2f, cy, if (result?.second == false) UiTheme.error else UiTheme.muted, UiTheme.smallSize, width - 4f)
    }

    private fun drawRow(draw: UiDraw, profile: ConfigProfile, row: UiRect) {
        draw.card(row)
        val inner = row.inset(8f)
        when (profile.id) {
            renaming -> drawRename(draw, inner)
            deleting -> drawDelete(draw, profile, inner)
            else -> drawActions(draw, profile, inner)
        }
    }

    private fun drawRename(draw: UiDraw, inner: UiRect) {
        val save = button(draw, inner, inner.right, SWITCH_WIDTH, "Save") { commitRename() }
        val field = inner.copy(w = (save.x - 8f - inner.x).coerceAtLeast(0f))
        rename.draw(draw, field, "profile name")
        listHit(field) { x ->
            newName.active = false
            rename.focus(x, UiTextInput.content(field))
        }
    }

    private fun drawDelete(draw: UiDraw, profile: ConfigProfile, inner: UiRect) {
        val cancel = button(draw, inner, inner.right, SWITCH_WIDTH, "Cancel") { stopEditing() }
        val delete = button(draw, inner, cancel.x - 6f, SWITCH_WIDTH, "Delete") {
            run { "deleted ${profiles.delete(profile.id).name}" }
        }
        draw.text("delete ${profile.name}?", inner.x + 6f, inner.cy, maxWidth = delete.x - inner.x - 14f)
    }

    private fun drawActions(draw: UiDraw, profile: ConfigProfile, inner: UiRect) {
        val active = profile.id == profiles.activeId
        val delete = UiRect(inner.right - ICON_SIZE, inner.cy - ICON_SIZE / 2, ICON_SIZE, ICON_SIZE)
        val duplicate = delete.copy(x = delete.x - ICON_SIZE)
        draw.close(delete)
        drawDuplicate(draw, duplicate)
        if (draw.hovered(delete)) tooltip = "Delete"
        if (draw.hovered(duplicate)) tooltip = "Duplicate"
        listHit(delete) {
            stopEditing()
            deleting = profile.id
        }
        listHit(duplicate) { run { "copied ${profile.name} to ${profiles.duplicate(profile.id).name}" } }

        val renameButton = button(draw, inner, duplicate.x - 6f, RENAME_WIDTH, "Rename") {
            stopEditing()
            newName.active = false
            renaming = profile.id
            rename.replace(profile.name)
            rename.selectAll()
        }
        val state = UiRect(renameButton.x - 6f - SWITCH_WIDTH, inner.y, SWITCH_WIDTH, inner.h)
        if (active) {
            draw.centered("Active", state, UiTheme.accent)
        } else {
            button(draw, inner, state.right, SWITCH_WIDTH, "Switch") { run { ConfigTransfer.switched(profiles.switch(profile.id)) } }
        }
        draw.text(profile.name, inner.x + 6f, inner.cy, maxWidth = state.x - inner.x - 14f, strong = active)
    }

    private fun drawDuplicate(draw: UiDraw, box: UiRect) {
        val over = draw.hovered(box)
        if (over) draw.fill(box, if (draw.pressed) UiTheme.pressed else UiTheme.selected, UiTheme.controlRadius)
        val color = if (over) UiTheme.text else UiTheme.secondary
        val x = box.cx - 5f
        val y = box.cy - 5f
        fun stroke(x1: Float, y1: Float, x2: Float, y2: Float) =
            draw.line(x + x1, y + y1, x + x2, y + y2, color, ICON_STROKE, PaintStrokeCap.ROUND)
        stroke(3f, 3f, 10f, 3f)
        stroke(10f, 3f, 10f, 10f)
        stroke(10f, 10f, 3f, 10f)
        stroke(3f, 10f, 3f, 3f)
        stroke(0f, 7f, 0f, 0f)
        stroke(0f, 0f, 7f, 0f)
    }

    private fun button(draw: UiDraw, row: UiRect, right: Float, width: Float, label: String, press: () -> Unit): UiRect {
        val box = UiRect(right - width, row.y, width, row.h)
        draw.button(box, label)
        listHit(box) { press() }
        return box
    }

    private fun listHit(box: UiRect, run: (Float) -> Unit) {
        if (viewport.intersects(box)) listHits += Hit(box, run)
    }

    private fun create() {
        if (run { "saved your settings as ${profiles.create(newName.value).name}" }) {
            newName.replace("")
            scroll.reveal((rows.size - 1) * ROW_STEP, rows.size * ROW_STEP)
        }
    }

    private fun commitRename() {
        val id = renaming ?: return
        val name = rename.value
        if (rows.any { it.id == id && it.name == name }) return stopEditing()
        run { "renamed to ${profiles.rename(id, name).name}" }
    }

    private fun run(action: () -> String): Boolean {
        val result = ConfigTransfer.attempt(action)
        if (result.second) stopEditing()
        status = result
        refresh()
        return result.second
    }

    private fun refresh() {
        val result = ConfigTransfer.attempt {
            rows = profiles.list()
            ""
        }
        if (!result.second) status = result
    }

    private fun stopEditing() {
        rename.active = false
        renaming = null
        deleting = null
        status = null
    }

    internal fun click(x: Float, y: Float): Boolean {
        if (scroll.click(x, y)) return true
        val hit = pinnedHits.lastOrNull { it.box.contains(x, y) }
            ?: listHits.takeIf { viewport.contains(x, y) }?.lastOrNull { it.box.contains(x, y) }
            ?: return false
        hit.run(x)
        return true
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean =
        event.button() == InputConstants.MOUSE_BUTTON_LEFT && click(toUi(event.x()), toUi(event.y()))

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean =
        event.button() == InputConstants.MOUSE_BUTTON_LEFT && scroll.drag(toUi(event.y()))

    override fun mouseReleased(event: MouseButtonEvent): Boolean =
        event.button() == InputConstants.MOUSE_BUTTON_LEFT && scroll.release()

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean =
        scroll.wheel(toUi(x), toUi(y), scrollY)

    override fun keyPressed(event: KeyEvent): Boolean {
        when {
            event.isEscape && (renaming != null || deleting != null) -> stopEditing()
            event.isEscape -> onClose()
            event.isConfirmation && rename.active -> commitRename()
            event.isConfirmation && newName.active -> create()
            else -> return rename.key(event) || newName.key(event)
        }
        return true
    }

    override fun charTyped(event: CharacterEvent): Boolean = rename.type(event) || newName.type(event)

    override fun removed() {
        rename.active = false
        newName.active = false
        super.removed()
    }

    private companion object {
        const val FRAME_WIDTH = 540f
        const val HEADER_HEIGHT = 48f
        const val PAD = 16f
        const val TOP_HEIGHT = 78f
        const val ROW_HEIGHT = 42f
        const val ROW_GAP = 6f
        const val ROW_STEP = ROW_HEIGHT + ROW_GAP
        const val MIN_ROWS = 4
        const val MAX_ROWS = 9
        const val SAVE_WIDTH = 112f
        const val SWITCH_WIDTH = 64f
        const val RENAME_WIDTH = 68f
        const val ICON_SIZE = 24f
        const val ICON_STROKE = 1.3f
    }
}
