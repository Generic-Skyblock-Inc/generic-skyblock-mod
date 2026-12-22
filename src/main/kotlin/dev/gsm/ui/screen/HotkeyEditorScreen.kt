package dev.gsm.ui.screen

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.features.general.CommandHotkeys
import dev.gsm.features.general.Hotkey
import dev.gsm.features.general.HotkeyCodec
import dev.gsm.features.general.HotkeyDraft
import dev.gsm.features.general.HotkeyDrafts
import dev.gsm.features.general.HotkeyProblem
import dev.gsm.features.general.ShortcutIslands
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTextInput
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.InputUtil
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import org.slf4j.LoggerFactory
import java.io.IOException
import kotlin.math.ceil

internal class HotkeyEditorScreen(
    parent: Screen?,
    loadHotkeys: () -> List<Hotkey> = CommandHotkeys::load,
    private val writeHotkeys: (List<Hotkey>) -> Unit = CommandHotkeys::save,
) : GsmSkijaScreen("Command Hotkeys", parent) {
    private enum class Part { COMMAND, KEY, ISLANDS, ISLAND, TOGGLE, DELETE, ENABLE, CLOSE }
    private data class Control(val part: Part, val draft: HotkeyDraft? = null, val island: String? = null)
    private var control: Control? = null
    private data class Focus(val draft: HotkeyDraft)
    private data class Hit(val bounds: UiRect, val activate: (Float) -> Unit)
    private data class RowBoxes(val key: UiRect, val arrow: UiRect, val command: UiRect, val islands: UiRect)

    private val drafts = HotkeyDrafts()
    private val inputs = HashMap<HotkeyDraft, UiTextInput>()
    private val toggles = HashMap<HotkeyDraft, Float>()
    private val scroll = UiScroll()
    private val pinnedHits = mutableListOf<Hit>()
    private val listHits = mutableListOf<Hit>()
    private var focus: Focus? = null
    private var listening: HotkeyDraft? = null
    private var expanded: HotkeyDraft? = null
    private var reveal: HotkeyDraft? = null
    private var saved: List<Hotkey> = emptyList()
    private var writable = false
    private var unsavedToggle = false
    private var status: String? = null
    private var tooltip: String? = null
    private var featureToggle: Float? = null
    private var closeBox = UiRect(0f, 0f, 0f, 0f)
    private var viewport = closeBox

    init {
        try {
            saved = loadHotkeys()
            writable = true
        } catch (error: IOException) {
            logger.warn("Hotkey editor: could not read hotkeys", error)
            status = "could not read hotkeys"
        } catch (error: IllegalArgumentException) {
            logger.warn("Hotkey editor: hotkeys file was corrupt", error)
            status = "hotkeys file was broken, started fresh"
            writable = true
        }
        drafts.load(saved)
    }

    override fun uiScale() = framedMenuScale()

    internal override fun draw(draw: UiDraw, seconds: Float) = draw(draw, seconds, UiRect(0f, 0f, uiWidth, uiHeight))

    internal fun draw(draw: UiDraw, seconds: Float, screen: UiRect) {
        keepTrailingRow()
        val frame = MenuCards.frame(screen)
        val header = frame.copy(h = HEADER_HEIGHT)
        val body = UiRect(frame.x, header.bottom, frame.w, (frame.bottom - header.bottom).coerceAtLeast(0f))

        draw.shadow(frame, UiTheme.frameRadius)
        draw.outlined(frame, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        draw.divider(frame.x, frame.right, header.bottom)
        draw.border(frame, UiTheme.outline, UiTheme.frameRadius)

        pinnedHits.clear()
        listHits.clear()
        tooltip = null

        drawHeader(draw, header)
        draw.clipped(body) { drawList(draw, body, seconds) }
        tooltip?.let { draw.tooltip(it, screen) }
    }

    private fun drawHeader(draw: UiDraw, header: UiRect) {
        val left = header.x + PAD
        closeBox = MenuCards.closeBox(header)
        draw.close(closeBox)
        mark(draw, Control(Part.CLOSE), closeBox)
        draw.title("Command Hotkeys", left, header.cy, (closeBox.x - 10 - left).coerceAtLeast(0f))
        status?.let { draw.text(it, left, header.bottom - 7, UiTheme.error, UiTheme.smallSize, closeBox.x - left) }
    }

    private fun drawList(draw: UiDraw, pane: UiRect, seconds: Float) {
        val left = pane.x + PAD
        val right = pane.right - maxOf(PAD, UiScroll.CONTENT_GUTTER)
        val width = (right - left).coerceAtLeast(0f)

        val head = UiRect(left, pane.y + TOP_PAD, width, PANE_HEAD_HEIGHT)
        drawPaneHeader(draw, head, seconds)

        val colHeadY = head.bottom + 6f + COL_HEAD_HEIGHT / 2
        val columns = rowBoxes(left, 0f, width)
        draw.text("Key", columns.key.x + 4f, colHeadY, UiTheme.muted, LABEL_SIZE, columns.key.w - 4f)
        draw.text("Command", columns.command.x + 4f, colHeadY, UiTheme.muted, LABEL_SIZE, columns.command.w - 4f)
        draw.text("Only On", columns.islands.x + 4f, colHeadY, UiTheme.muted, LABEL_SIZE, columns.islands.w - 4f)

        val listTop = head.bottom + 6f + COL_HEAD_HEIGHT + 4f
        viewport = UiRect(pane.x, listTop, pane.w, (pane.bottom - 10f - listTop).coerceAtLeast(0f))
        val rows = drafts.drafts
        val contentHeight = rows.sumOf { (blockHeight(it, width) + ROW_GAP).toDouble() }.toFloat() + 4f
        val origin = listTop - scroll.layout(viewport, contentHeight, seconds, trackInset = 4f)

        draw.clipped(viewport) {
            var y = origin
            for (draft in rows.toList()) {
                val height = blockHeight(draft, width)
                if (reveal === draft) {
                    val top = y - origin
                    val selectedIsland = control?.takeIf { it.part == Part.ISLAND && it.draft === draft }?.island
                    val islandIndex = ShortcutIslands.options.indexOf(selectedIsland)
                    if (islandIndex >= 0) {
                        val gridTop = top + height - gridHeight(width) + GRID_PAD
                        val cellTop = gridTop + islandIndex / gridColumns((width - 2 * GRID_PAD).coerceAtLeast(1f)) * CELL_HEIGHT
                        scroll.reveal(cellTop, cellTop + CELL_HEIGHT)
                    } else scroll.reveal(top - ROW_GAP, top + ROW_HEIGHT + ROW_GAP)
                    reveal = null
                }
                if (viewport.intersects(UiRect(left, y, width, height))) {
                    drawRow(draw, draft, left, y, width, draft === rows.last(), seconds)
                }
                y += height + ROW_GAP
            }
        }
        scroll.draw(draw)
    }

    private fun drawPaneHeader(draw: UiDraw, box: UiRect, seconds: Float) {
        val toggleBox = UiRect(box.right - PANE_TOGGLE_W, box.cy - PANE_TOGGLE_H / 2, PANE_TOGGLE_W, PANE_TOGGLE_H)
        draw.rowHover(box)
        draw.text("Your Hotkeys", box.x + 4f, box.cy, UiTheme.secondary, UiTheme.smallSize, toggleBox.x - box.x - 12f, strong = true)
        val target = if (CommandHotkeys.enabled) 1f else 0f
        val position = UiAnim.approach(featureToggle ?: target, target, seconds)
        featureToggle = position
        draw.toggle(toggleBox, position)
        mark(draw, Control(Part.ENABLE), box)
        pinnedHits += Hit(box) { activate(Control(Part.ENABLE)) }
    }

    private fun drawRow(draw: UiDraw, draft: HotkeyDraft, left: Float, y: Float, width: Float, isTrailing: Boolean, seconds: Float) {
        val boxes = rowBoxes(left, y, width)
        val input = inputFor(draft)

        val capturing = listening === draft
        val keyLabel = when {
            capturing -> "Press a Key"
            draft.key.isEmpty() -> "Set Key"
            else -> InputUtil.displayName(draft.key)
        }
        val dimmed = !draft.enabled && focus?.draft !== draft && !capturing && expanded !== draft
        draw.faded(UiRect(left, y, boxes.islands.right - left, ROW_HEIGHT), if (dimmed) EditorRowActions.DIMMED else 1f) {
            draw.button(boxes.key, keyLabel, mono = !capturing && draft.key.isNotEmpty(), active = capturing)
            draw.icon(UiIcon.ARROW_RIGHT, boxes.arrow.cx, boxes.arrow.cy, if (isTrailing) UiTheme.outline else UiTheme.muted, 12f)
            input.draw(
                draw,
                boxes.command,
                if (isTrailing) "new hotkey command" else "command",
                mono = true,
                prefix = "/",
                size = FIELD_FONT_SIZE,
                quiet = isTrailing && input.value.isEmpty(),
            )
            draw.button(boxes.islands, islandsLabel(draft.islands), active = expanded === draft)
        }
        mark(draw, Control(Part.KEY, draft), boxes.key)
        listHit(boxes.key) { startListening(draft) }
        mark(draw, Control(Part.COMMAND, draft), boxes.command)
        listHit(boxes.command) { x -> focusCommand(draft, x, boxes.command) }
        if (draft.islands.size > 1 && draw.hovered(boxes.islands)) tooltip = draft.islands.joinToString(", ")
        val selector = Control(Part.ISLANDS, draft)
        mark(draw, selector, boxes.islands)
        listHit(boxes.islands) { activate(selector) }

        if (!isTrailing) drawActions(draw, draft, EditorRowActions(UiRect(left, y, width, ROW_HEIGHT)), seconds)

        var below = y + ROW_HEIGHT
        rowProblem(draft)?.let { problem ->
            draw.fill(boxes.command, ERROR_TINT, UiTheme.controlRadius)
            draw.border(boxes.command, UiTheme.error)
            draw.text(reason(problem), left + 4f, below + ERROR_GAP + ERROR_HEIGHT / 2, UiTheme.error, LABEL_SIZE, width - 4f)
            below += ERROR_GAP + ERROR_HEIGHT
        }
        if (expanded === draft) drawIslandGrid(draw, draft, UiRect(left, below + GRID_GAP, width, gridHeight(width)))
    }

    private fun drawActions(draw: UiDraw, draft: HotkeyDraft, actions: EditorRowActions, seconds: Float) {
        val target = if (draft.enabled) 1f else 0f
        val position = UiAnim.approach(toggles[draft] ?: target, target, seconds)
        toggles[draft] = position
        draw.toggle(actions.toggle, position)
        draw.close(actions.delete)
        if (draw.hovered(actions.toggle)) tooltip = if (draft.enabled) "On" else "Off"
        for ((part, box) in listOf(Part.TOGGLE to actions.toggle, Part.DELETE to actions.delete)) {
            val button = Control(part, draft)
            mark(draw, button, box)
            listHit(box) { activate(button) }
        }
    }

    private fun drawIslandGrid(draw: UiDraw, draft: HotkeyDraft, area: UiRect) {
        draw.outlined(area, UiTheme.frame, UiTheme.divider, UiTheme.cardRadius)
        val inner = area.inset(GRID_PAD)
        val cellWidth = gridCellWidth(inner.w)
        val columns = gridColumns(inner.w)
        for ((index, island) in ShortcutIslands.options.withIndex()) {
            val cell = UiRect(inner.x + index % columns * cellWidth, inner.y + index / columns * CELL_HEIGHT, cellWidth - 4f, CELL_HEIGHT)
            val button = Control(Part.ISLAND, draft, island)
            if (!viewport.intersects(cell)) continue
            val checked = island in draft.islands
            draw.rowHover(cell)
            draw.checkbox(UiRect(cell.x + 6f, cell.cy - 7f, 14f, 14f), checked)
            draw.text(island, cell.x + 26f, cell.cy, if (checked) UiTheme.text else UiTheme.secondary, UiTheme.smallSize, cell.w - 30f)
            mark(draw, button, cell)
            listHit(cell) { activate(button) }
        }
    }

    private fun rowBoxes(left: Float, y: Float, width: Float): RowBoxes {
        val keyWidth = (width * 0.17f).coerceIn(72f, 120f)
        val islandsWidth = (width * 0.2f).coerceIn(76f, 130f)
        val key = UiRect(left, y, keyWidth, ROW_HEIGHT)
        val arrow = UiRect(key.right, y, ARROW_WIDTH, ROW_HEIGHT)
        val islands = UiRect(left + width - EditorRowActions.WIDTH - islandsWidth, y, islandsWidth, ROW_HEIGHT)
        val command = UiRect(arrow.right, y, (islands.x - GAP - arrow.right).coerceAtLeast(0f), ROW_HEIGHT)
        return RowBoxes(key, arrow, command, islands)
    }

    private fun islandsLabel(islands: Set<String>): String = when (islands.size) {
        0 -> "Everywhere"
        1 -> islands.single()
        else -> "${islands.size} Islands"
    }

    private fun blockHeight(draft: HotkeyDraft, width: Float): Float =
        ROW_HEIGHT +
            (if (rowProblem(draft) != null) ERROR_GAP + ERROR_HEIGHT else 0f) +
            (if (expanded === draft) GRID_GAP + gridHeight(width) else 0f)

    private fun gridCellWidth(width: Float): Float =
        minOf(width, ShortcutIslands.options.maxOf { SkijaFonts.measureWidth(it, UiTheme.smallSize) } + 40f)

    private fun gridColumns(width: Float): Int = (width / gridCellWidth(width)).toInt().coerceAtLeast(1)

    private fun gridHeight(width: Float): Float {
        val inner = (width - GRID_PAD * 2).coerceAtLeast(1f)
        val rows = ceil(ShortcutIslands.options.size / gridColumns(inner).toFloat()).toInt()
        return rows * CELL_HEIGHT + GRID_PAD * 2
    }

    private fun rowProblem(draft: HotkeyDraft): HotkeyProblem? =
        if (focus?.draft === draft) null else drafts.problem(draft)

    private fun reason(problem: HotkeyProblem): String = when (problem) {
        HotkeyProblem.NO_COMMAND -> "needs a command"
        HotkeyProblem.TOO_LONG -> "command is too long"
    }

    private fun keepTrailingRow() {
        val rows = drafts.drafts
        for (draft in rows.toList()) {
            val inUse = focus?.draft === draft || listening === draft || expanded === draft
            if (draft !== rows.last() && draft.saved == null && drafts.isBlank(draft) && !inUse) {
                drafts.delete(draft)
                forget(draft)
            }
        }
        if (rows.lastOrNull()?.let { it.saved == null && drafts.isBlank(it) } != true) drafts.add()
    }

    private fun forget(draft: HotkeyDraft) {
        inputs.remove(draft)
        toggles.remove(draft)
    }

    private fun inputFor(draft: HotkeyDraft): UiTextInput = inputs.getOrPut(draft) { UiTextInput(draft.command) }

    private fun listHit(box: UiRect, activate: (Float) -> Unit) {
        if (viewport.intersects(box)) listHits += Hit(box, activate)
    }

    private fun mark(draw: UiDraw, target: Control, box: UiRect) {
        if (control == target) draw.border(box, UiTheme.accent)
    }

    private fun focusStart(draft: HotkeyDraft) {
        focus?.let { inputFor(it.draft).active = false }
        listening = null
        control = Control(Part.COMMAND, draft)
        focus = Focus(draft)
        inputFor(draft).active = true
        reveal = draft
    }

    private fun moveFocus(backward: Boolean) {
        keepTrailingRow()
        val controls = buildList {
            for (draft in drafts.drafts) {
                add(Control(Part.COMMAND, draft))
                add(Control(Part.KEY, draft))
                add(Control(Part.ISLANDS, draft))
                if (expanded === draft) ShortcutIslands.options.forEach { add(Control(Part.ISLAND, draft, it)) }
                if (draft !== drafts.drafts.last()) listOf(Part.TOGGLE, Part.DELETE).forEach { add(Control(it, draft)) }
            }
            add(Control(Part.ENABLE))
            add(Control(Part.CLOSE))
        }
        val next = nextEditorControl(controls, control, backward)
        blurAll()
        control = next
        reveal = next.draft
        if (next.part == Part.COMMAND) focusStart(checkNotNull(next.draft))
    }

    private fun activate(target: Control) {
        blurAll()
        control = target
        val draft = target.draft
        when (target.part) {
            Part.CLOSE -> onClose()
            Part.ENABLE -> {
                CommandHotkeys.enabled = !CommandHotkeys.enabled
                saveToggle()
            }
            Part.KEY -> startListening(checkNotNull(draft))
            Part.COMMAND -> focusStart(checkNotNull(draft))
            Part.ISLANDS -> expanded = if (expanded === draft) null else draft
            Part.ISLAND -> {
                val island = checkNotNull(target.island)
                checkNotNull(draft)
                draft.islands = if (island in draft.islands) draft.islands - island else draft.islands + island
                persist()
            }
            Part.TOGGLE -> {
                checkNotNull(draft)
                draft.enabled = !draft.enabled
                persist()
            }
            Part.DELETE -> {
                delete(checkNotNull(draft))
                control = null
            }
        }
    }

    private fun startListening(draft: HotkeyDraft) {
        blurAll()
        control = Control(Part.KEY, draft)
        listening = draft
        reveal = draft
    }

    private fun focusCommand(draft: HotkeyDraft, x: Float, box: UiRect) {
        control = Control(Part.COMMAND, draft)
        val current = focus
        if (current == null || current.draft !== draft) {
            blurAll()
            focus = Focus(draft)
        }
        val content = UiTextInput.content(box, prefix = "/", mono = true, size = FIELD_FONT_SIZE)
        inputFor(draft).focus(x, content, mono = true, size = FIELD_FONT_SIZE)
    }

    private fun blurAll() {
        listening = null
        val current = focus ?: return
        focus = null
        inputFor(current.draft).active = false
        current.draft.command = inputFor(current.draft).value
        persist()
    }

    private fun delete(draft: HotkeyDraft) {
        if (focus?.draft === draft) {
            inputFor(draft).active = false
            focus = null
        }
        blurAll()
        if (expanded === draft) expanded = null
        drafts.delete(draft)
        forget(draft)
        persist()
    }

    private fun saveToggle(): Boolean {
        unsavedToggle = !saveConfig()
        status = if (unsavedToggle) "could not save settings" else null
        return !unsavedToggle
    }

    private fun persist(): Boolean {
        val next = drafts.hotkeys()
        if (next == saved) return true
        if (!writable) {
            status = "could not read hotkeys"
            return false
        }
        return try {
            writeHotkeys(next)
            saved = next
            drafts.markSaved()
            status = null
            true
        } catch (error: IOException) {
            logger.warn("Hotkey editor: could not save hotkeys", error)
            status = "could not save hotkeys"
            false
        }
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
            val capturing = listening ?: return false
            InputUtil.mouseKey(event.buttonInfo())?.let { captureKey(capturing, it) }
            return true
        }
        control = null
        val x = toUi(event.x())
        val y = toUi(event.y())
        if (closeBox.contains(x, y)) {
            onClose()
            return true
        }
        if (scroll.click(x, y)) {
            blurAll()
            return true
        }
        val hit = pinnedHits.lastOrNull { it.bounds.contains(x, y) }
            ?: (if (viewport.contains(x, y)) listHits.lastOrNull { it.bounds.contains(x, y) } else null)
        if (hit == null) {
            blurAll()
            return false
        }
        listening = null
        hit.activate(x)
        return true
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean =
        scroll.wheel(toUi(x), toUi(y), scrollY)

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        return scroll.drag(toUi(event.y()))
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        return scroll.release()
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val capturing = listening
        if (capturing != null) {
            captureKey(capturing, event)
            return true
        }
        if (event.key() == InputConstants.KEY_TAB) {
            moveFocus(event.hasShiftDown())
            return true
        }
        val current = focus
        if (current == null) {
            if (event.isConfirmation && control != null) {
                activate(checkNotNull(control))
                return true
            }
            if (event.isEscape && expanded != null) {
                expanded = null
                return true
            }
            return super.keyPressed(event)
        }
        val input = inputFor(current.draft)
        when {
            event.isEscape -> onClose()
            event.isConfirmation -> blurAll()
            input.key(event) -> current.draft.command = input.value
        }
        return true
    }

    private fun captureKey(draft: HotkeyDraft, event: KeyEvent) {
        when {
            event.isEscape -> listening = null
            event.key() == InputConstants.KEY_BACKSPACE || event.key() == InputConstants.KEY_DELETE -> {
                listening = null
                draft.key = ""
                persist()
            }
            else -> {
                val key = InputUtil.input(event)
                if (key == InputConstants.UNKNOWN) return
                listening = null
                draft.key = key.name
                persist()
            }
        }
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (listening != null) return true
        val current = focus ?: return false
        val input = inputFor(current.draft)
        if (input.type(event)) current.draft.command = input.value
        return true
    }

    public override fun canClose(): Boolean {
        val invalid = drafts.drafts.firstOrNull { drafts.problem(it) != null || (it.saved != null && drafts.isBlank(it)) }
        if (invalid != null) {
            focusStart(invalid)
            status = reason(drafts.problem(invalid) ?: HotkeyProblem.NO_COMMAND)
            return false
        }
        if (persist()) {
            if (!unsavedToggle || saveToggle()) return true
            focus?.let { inputFor(it.draft).active = false }
            focus = null
            control = Control(Part.ENABLE)
            return false
        }
        val failed = focus?.draft ?: control?.draft ?: drafts.drafts.firstOrNull {
            it.saved != HotkeyCodec.clean(it.key, it.command, it.islands, it.enabled)
        } ?: drafts.drafts.firstOrNull()
        if (failed != null) focusStart(failed)
        return false
    }

    override fun removed() {
        focus?.let { inputFor(it.draft).active = false }
        reveal = null
        scroll.release()
        super.removed()
    }

    private companion object {
        val logger = LoggerFactory.getLogger(HotkeyEditorScreen::class.java)
        val ERROR_TINT = 0x12F2938C

        const val HEADER_HEIGHT = 48f
        const val PAD = 18f
        const val TOP_PAD = 12f
        const val PANE_HEAD_HEIGHT = 20f
        const val COL_HEAD_HEIGHT = 15f
        const val ROW_HEIGHT = 30f
        const val ROW_GAP = 7f
        const val ARROW_WIDTH = 18f
        const val GAP = 6f
        const val ERROR_GAP = 3f
        const val ERROR_HEIGHT = 13f
        const val GRID_GAP = 6f
        const val GRID_PAD = 6f
        const val CELL_HEIGHT = 24f
        const val FIELD_FONT_SIZE = 12f
        const val LABEL_SIZE = 11f
        const val PANE_TOGGLE_W = 32f
        const val PANE_TOGGLE_H = 17f
    }
}
