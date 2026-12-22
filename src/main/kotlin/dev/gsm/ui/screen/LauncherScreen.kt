package dev.gsm.ui.screen

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.features.general.LaunchAction
import dev.gsm.features.general.LaunchEntry
import dev.gsm.features.general.LaunchKind
import dev.gsm.features.general.LaunchRow
import dev.gsm.features.general.Launcher
import dev.gsm.features.general.LauncherSearch
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiHint
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTextInput
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.icon
import dev.gsm.util.InputUtil
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent

internal fun launcherShortcutNumber(key: Int): Int? =
    if (key in InputConstants.KEY_1..InputConstants.KEY_9) key - InputConstants.KEY_1 + 1 else null

class LauncherScreen internal constructor(parent: Screen? = null) : GsmSkijaScreen("Launcher", parent) {
    private val entries = Launcher.entries()
    private val hereLabel = Launcher.hereLabel()
    private val search = UiTextInput()
    private val scroll = UiScroll()
    private var rows = emptyList<LaunchRow>()
    private var rowQuery: String? = null
    private var selected = 0
    private var revealSelected = false
    private var openKeyReleased = false
    private var closeOnOpenKeyRelease = false
    private var panel = UiRect(0f, 0f, 0f, 0f)
    private var list = panel
    private var hitRows = emptyList<Pair<LaunchRow.Item, UiRect>>()

    private val items get() = rows.filterIsInstance<LaunchRow.Item>()

    override fun init() {
        super.init()
        search.active = true
    }

    override fun uiScale() = framedMenuScale()

    internal override fun draw(draw: UiDraw, seconds: Float) {
        if (!InputUtil.isHeld(Launcher.openKey.value)) openKeyReleased = true
        refreshRows()
        val screen = UiRect(0f, 0f, uiWidth, uiHeight)
        val width = minOf(PANEL_WIDTH, screen.w - 32).coerceAtLeast(1f)
        val listHeight = minOf(rows.sumOf { rowHeight(it).toDouble() }.toFloat(), MAX_LIST_HEIGHT, screen.h * .6f).coerceAtLeast(EMPTY_HEIGHT)
        val height = PADDING + FIELD_HEIGHT + GAP + listHeight + FOOTER_HEIGHT
        panel = UiRect((screen.w - width) / 2, (screen.h * .2f).coerceAtMost(screen.h - height).coerceAtLeast(0f), width, height)
        draw.shadow(panel, UiTheme.frameRadius)
        draw.outlined(panel, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)

        val field = UiRect(panel.x + PADDING, panel.y + PADDING, panel.w - PADDING * 2, FIELD_HEIGHT)
        search.draw(draw, field, placeholder(), icon = true)
        list = UiRect(panel.x + 6, field.bottom + GAP, panel.w - 12, listHeight)
        drawRows(draw, seconds)

        val footer = UiRect(panel.x, list.bottom, panel.w, FOOTER_HEIGHT)
        draw.divider(panel.x + 1, panel.right - 1, footer.y)
        drawFooter(draw, footer)
    }

    private fun drawRows(draw: UiDraw, seconds: Float) {
        if (items.isEmpty()) {
            draw.centered(if (search.value.isBlank()) "type to search features" else "no matches", list, UiTheme.muted)
            hitRows = emptyList()
            return
        }
        val content = rows.sumOf { rowHeight(it).toDouble() }.toFloat()
        val chosen = items.getOrNull(selected)
        var y = 0f
        val placed = rows.map { row -> (row to UiRect(list.x, list.y + y, list.w, rowHeight(row))).also { y += rowHeight(row) } }
        if (revealSelected) {
            placed.firstOrNull { (row, _) -> row is LaunchRow.Item && row.entry === chosen?.entry }?.let { (_, box) ->
                scroll.reveal(box.y - list.y, box.bottom - list.y)
            }
            revealSelected = false
        }
        val offset = scroll.layout(list, content, seconds)
        val hits = mutableListOf<Pair<LaunchRow.Item, UiRect>>()
        draw.clipped(list) {
            for ((row, base) in placed) {
                val box = base.copy(y = base.y - offset)
                if (!list.intersects(box)) continue
                when (row) {
                    is LaunchRow.Header -> draw.text(row.label, box.x + 10, box.cy + 2, UiTheme.muted, UiTheme.smallSize)
                    is LaunchRow.Item -> {
                        drawItem(draw, row, box, row.entry === chosen?.entry)
                        hits += row to box
                    }
                }
            }
        }
        scroll.draw(draw)
        hitRows = hits
    }

    private fun drawItem(draw: UiDraw, row: LaunchRow.Item, box: UiRect, highlighted: Boolean) {
        val entry = row.entry
        val inner = UiRect(box.x, box.y + 1, box.w - UiScroll.HIT_WIDTH, box.h - 2)
        draw.rowHover(inner, highlighted)
        draw.icon(iconFor(entry), inner.x + 16, inner.cy, if (highlighted) UiTheme.text else UiTheme.secondary, 14f)
        val number = row.number?.toString().orEmpty()
        val numberX = inner.right - 10
        if (number.isNotEmpty()) draw.textRight(number, numberX, inner.cy, UiTheme.muted, UiTheme.smallSize, mono = true)
        val stateRight = numberX - 14
        val on = entry.state?.invoke()
        if (on != null) draw.circle(stateRight - 4, inner.cy, 3.5f, if (on) UiTheme.accent else UiTheme.outline)
        val detailRight = stateRight - if (on != null) 16 else 0
        val titleX = inner.x + 32
        val titleWidth = minOf(SkijaFonts.measureWidth(entry.title, UiTheme.bodySize), (detailRight - titleX) * .65f)
        draw.text(entry.title, titleX, inner.cy, if (on == false) UiTheme.secondary else UiTheme.text, maxWidth = titleWidth)
        val detailX = titleX + titleWidth + 10
        draw.text(entry.detail, detailX, inner.cy, UiTheme.muted, UiTheme.smallSize, maxWidth = detailRight - detailX)
    }

    private fun placeholder(): String =
        if (hereLabel != null) "search features, warps, /commands, ${hereLabel.lowercase()}" else "search features, warps, /commands"

    private fun drawFooter(draw: UiDraw, footer: UiRect) {
        val entry = items.getOrNull(selected)?.entry
        val actions = listOfNotNull(
            entry?.let { UiHint("enter", it.primary.label) },
            entry?.secondary?.let { UiHint("shift enter", it.label) },
        )
        val controls = listOfNotNull(
            UiHint("ctrl 1-9", "pick").takeIf { items.any { it.number != null } },
            UiHint("esc", if (search.value.isEmpty()) "close" else "clear"),
        )
        val left = footer.x + PADDING
        val right = footer.right - PADDING
        val controlsWidth = hintsWidth(controls)
        val actionsWidth = hintsWidth(actions)
        val shownControls = if (actionsWidth + controlsWidth + HINT_GAP > right - left) controls.takeLast(1) else controls
        var x = left
        for (hint in actions) x = drawHint(draw, hint, x, footer.cy) + HINT_GAP
        x = right - hintsWidth(shownControls)
        for (hint in shownControls) x = drawHint(draw, hint, x, footer.cy) + HINT_GAP
    }

    private fun drawHint(draw: UiDraw, hint: UiHint, x: Float, cy: Float): Float {
        val keyWidth = SkijaFonts.measureWidth(hint.input, UiTheme.smallSize) + KEY_PADDING * 2
        val key = UiRect(x, cy - KEY_HEIGHT / 2, keyWidth, KEY_HEIGHT)
        draw.outlined(key, UiTheme.raised, UiTheme.outline, UiTheme.markRadius)
        draw.text(hint.input, key.x + KEY_PADDING, cy, UiTheme.secondary, UiTheme.smallSize)
        val labelX = key.right + 6
        draw.text(hint.effect, labelX, cy, UiTheme.muted, UiTheme.smallSize)
        return labelX + SkijaFonts.measureWidth(hint.effect, UiTheme.smallSize)
    }

    private fun hintsWidth(hints: List<UiHint>): Float = hints.sumOf { hint ->
        (SkijaFonts.measureWidth(hint.input, UiTheme.smallSize) + KEY_PADDING * 2 + 6 + SkijaFonts.measureWidth(hint.effect, UiTheme.smallSize)).toDouble()
    }.toFloat() + HINT_GAP * (hints.size - 1).coerceAtLeast(0)

    private fun refreshRows() {
        val query = search.value
        if (query == rowQuery) return
        rowQuery = query
        val command = if (query.startsWith("/")) Launcher.commandEntry(query) else null
        val matches = LauncherSearch.rows(entries, query.removePrefix("/"), Launcher.uses, hereLabel)
        rows = if (command == null) matches else listOf(LaunchRow.Item(command, null)) + matches.map {
            if (it is LaunchRow.Item) it.copy(number = it.number?.let { n -> n + 1 }?.takeIf { n -> n <= LauncherSearch.NUMBERED }) else it
        }
        selected = 0
        scroll.reset()
    }

    private fun move(delta: Int) {
        refreshRows()
        val count = items.size
        if (count == 0) return
        selected = (selected + delta).mod(count)
        revealSelected = true
    }

    private fun run(entry: LaunchEntry, action: LaunchAction) {
        Launcher.used(entry)
        if (action.keepOpen) {
            action.run()
            return
        }
        action.run()
        minecraft.schedule { if (minecraft.gui.screen() === this) onClose() }
    }

    private fun activate(entry: LaunchEntry, secondary: Boolean) {
        val action = if (secondary) entry.secondary ?: return else entry.primary
        run(entry, action)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        refreshRows()
        val openKey = InputUtil.matchesKey(Launcher.openKey.value, event)
        closeOnOpenKeyRelease = openKey && openKeyReleased
        if (openKey) return true
        val chosen = items.getOrNull(selected)?.entry
        when {
            event.isEscape -> if (search.value.isEmpty()) onClose() else search.replace("")
            event.isConfirmation -> chosen?.let { activate(it, event.hasShiftDown()) }
            event.key() == InputConstants.KEY_DOWN -> move(1)
            event.key() == InputConstants.KEY_UP -> move(-1)
            event.key() == InputConstants.KEY_TAB -> move(if (event.hasShiftDown()) -1 else 1)
            event.key() == InputConstants.KEY_PAGEDOWN -> move(PAGE)
            event.key() == InputConstants.KEY_PAGEUP -> move(-PAGE)
            event.hasControlDown() && event.key() in InputConstants.KEY_1..InputConstants.KEY_9 -> {
                val number = launcherShortcutNumber(event.key())
                val index = items.indexOfFirst { it.number == number }
                if (index >= 0) {
                    selected = index
                    revealSelected = true
                    activate(items[index].entry, event.hasShiftDown())
                }
            }
            else -> return search.key(event) || super.keyPressed(event)
        }
        return true
    }

    override fun keyReleased(event: KeyEvent): Boolean {
        if (!InputUtil.matchesKey(Launcher.openKey.value, event)) return super.keyReleased(event)
        if (closeOnOpenKeyRelease) onClose()
        return true
    }

    override fun charTyped(event: CharacterEvent): Boolean = search.type(event)

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        InputUtil.mouseKey(event.buttonInfo())?.let { if (InputUtil.matchesKey(Launcher.openKey.value, it)) return keyPressed(it) }
        val x = toUi(event.x())
        val y = toUi(event.y())
        if (!panel.contains(x, y)) {
            onClose()
            return true
        }
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT && scroll.click(x, y)) return true
        if (!list.contains(x, y)) return true
        val hit = hitRows.firstOrNull { it.second.contains(x, y) }?.first ?: return true
        selected = items.indexOfFirst { it.entry === hit.entry }.coerceAtLeast(0)
        when (event.button()) {
            InputConstants.MOUSE_BUTTON_LEFT -> activate(hit.entry, secondary = false)
            InputConstants.MOUSE_BUTTON_RIGHT -> activate(hit.entry, secondary = true)
        }
        return true
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean = scroll.drag(toUi(event.y()))

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        InputUtil.mouseKey(event.buttonInfo())?.let { return keyReleased(it) }
        return scroll.release()
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean =
        scroll.wheel(toUi(x), toUi(y), scrollY)

    override fun removed() {
        search.active = false
        scroll.release()
        saveConfig()
        super.removed()
    }

    private fun iconFor(entry: LaunchEntry): UiIcon = when (entry.kind) {
        LaunchKind.FEATURE, LaunchKind.SETTING -> entry.category?.icon ?: UiIcon.GENERAL
        LaunchKind.PAGE -> UiIcon.SETTINGS
        LaunchKind.SHORTCUT, LaunchKind.ALIAS, LaunchKind.COMMAND -> UiIcon.CHAT
    }

    private fun rowHeight(row: LaunchRow) = if (row is LaunchRow.Header) HEADER_HEIGHT else ROW_HEIGHT

    private companion object {
        const val PANEL_WIDTH = 560f
        const val PADDING = 10f
        const val FIELD_HEIGHT = 34f
        const val GAP = 6f
        const val ROW_HEIGHT = 32f
        const val HEADER_HEIGHT = 24f
        const val MAX_LIST_HEIGHT = 380f
        const val EMPTY_HEIGHT = 64f
        const val FOOTER_HEIGHT = 34f
        const val KEY_HEIGHT = 18f
        const val KEY_PADDING = 5f
        const val HINT_GAP = 14f
        const val PAGE = 8
    }
}
