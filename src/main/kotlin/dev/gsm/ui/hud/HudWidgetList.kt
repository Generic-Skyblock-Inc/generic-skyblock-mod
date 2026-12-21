package dev.gsm.ui.hud

import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.popupBounds

internal class HudWidgetList(widgets: Collection<HudWidget>) {
    enum class Part { ROW, TOGGLE, SETTINGS }

    data class Hit(val widget: HudWidget, val part: Part)

    private data class Row(val widget: HudWidget, val box: UiRect, val toggle: UiRect, val settings: UiRect)

    private val allWidgets = widgets.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    private var query = ""
    var widgets = allWidgets
        private set
    private var scroll = 0
    private var visible = 0
    private var focused = 0
    private var rows = emptyList<Row>()
    private var rowArea = UiRect(0f, 0f, 0f, 0f)
    private val toggles = HashMap<HudWidget, Float>()
    private val opened = System.nanoTime()
    private val scrollLimit get() = (widgets.size - visible).coerceAtLeast(0)
    val focusedWidget get() = widgets.getOrNull(focused)
    val hasQuery get() = query.isNotEmpty()

    fun appendQuery(text: String) {
        if (text.isEmpty()) return
        setQuery(query + text)
    }

    fun backspace() {
        if (query.isEmpty()) return
        setQuery(query.dropLast(1))
    }

    fun clearQuery() = setQuery("")

    private fun setQuery(next: String) {
        if (query == next) return
        query = next
        val needle = query.trim().lowercase()
        widgets = if (needle.isEmpty()) allWidgets else allWidgets.filter {
            needle in it.label.lowercase() || needle in it.feature.name.lowercase()
        }
        scroll = 0
        focused = 0
    }

    fun draw(draw: UiDraw, anchor: UiRect, area: UiRect, selected: HudWidget?, seconds: Float): UiRect {
        val fitRows = ((area.h - HEADER - SEARCH_HEIGHT - 20f) / ROW).toInt().coerceAtLeast(1)
        val previousVisible = visible
        visible = minOf(MAX_ROWS, maxOf(1, widgets.size), fitRows)
        scroll = scroll.coerceIn(0, scrollLimit)
        if (previousVisible != visible) revealFocus()
        val box = popupBounds(anchor, area, WIDTH, HEADER + SEARCH_HEIGHT + visible * ROW + 8f)
        val searchBox = UiRect(box.x + 8f, box.y + HEADER + 2f, box.w - 16f, SEARCH_HEIGHT - 6f)
        rowArea = UiRect(box.x, box.y + HEADER + SEARCH_HEIGHT, box.w, (box.h - HEADER - SEARCH_HEIGHT - 4f).coerceAtLeast(0f))
        draw.faded(area, UiAnim.appear(opened)) {
            draw.shadow(box)
            draw.panel(box)
            val enabled = allWidgets.count { it.shown }
            draw.text("Widgets", box.x + 12f, box.y + HEADER / 2f + 2f, UiTheme.text, strong = true)
            draw.textRight("$enabled of ${allWidgets.size} on", box.right - 12f, box.y + HEADER / 2f + 2f, UiTheme.muted, UiTheme.smallSize)
            draw.field(searchBox, focused = query.isNotEmpty())
            draw.search(searchBox.x + 11f, searchBox.cy, if (query.isNotEmpty()) UiTheme.text else UiTheme.muted)
            val searchLabel = if (query.isEmpty()) "type to filter" else query
            val searchColor = if (query.isEmpty()) UiTheme.muted else UiTheme.text
            draw.text(searchLabel, searchBox.x + 22f, searchBox.cy, searchColor, UiTheme.smallSize, maxWidth = searchBox.w - 30f)
            draw.divider(box.x + 8f, box.right - 8f, rowArea.y - 2f)
            draw.clipped(rowArea) {
                if (widgets.isEmpty()) draw.text(if (query.isEmpty()) "no hud widgets here" else "no matches", box.x + 12f, rowArea.y + ROW / 2f, UiTheme.muted)
                rows = widgets.drop(scroll).take(visible).mapIndexed { index, widget -> drawRow(draw, widget, index, selected, seconds) }
            }
            if (visible > 0 && scrollLimit > 0) {
                UiScroll.thumbLayout(rowArea, rowArea.h * widgets.size / visible, rowArea.h * scroll / visible,
                    thumbWidth = 2f, minThumbHeight = 0f)?.let { draw.fill(it.thumb, UiTheme.edge, 1f) }
            }
        }
        return box
    }

    private fun drawRow(draw: UiDraw, widget: HudWidget, index: Int, selected: HudWidget?, seconds: Float): Row {
        val box = UiRect(rowArea.x + 4f, rowArea.y + index * ROW, rowArea.w - 8f, ROW)
        val toggle = UiRect(box.right - 6f - UiTheme.toggleWidth, box.cy - UiTheme.toggleHeight / 2f, UiTheme.toggleWidth, UiTheme.toggleHeight)
        val settings = UiRect(toggle.x - 6f - ICON, box.cy - ICON / 2f, ICON, ICON)
        if (widget === selected || scroll + index == focused || draw.hovered(box)) draw.fill(box, UiTheme.pressed, UiTheme.controlRadius)
        draw.text(widget.label, box.x + 8f, box.cy, if (widget.shown) UiTheme.text else UiTheme.muted, maxWidth = settings.x - box.x - 14f)
        draw.icon(UiIcon.SETTINGS, settings.cx, settings.cy, if (draw.hovered(settings)) UiTheme.text else UiTheme.muted, 13f)
        if (widget.offInSettings) {
            draw.textRight("in settings", toggle.right, box.cy, UiTheme.muted, UiTheme.smallSize)
        } else if (widget.canToggle) {
            val target = if (widget.shown) 1f else 0f
            val position = UiAnim.approach(toggles[widget] ?: target, target, seconds)
            toggles[widget] = position
            draw.toggle(toggle, position)
        }
        return Row(widget, box, toggle, settings)
    }

    fun hit(x: Float, y: Float): Hit? {
        if (!rowArea.contains(x, y)) return null
        val row = rows.lastOrNull { it.box.contains(x, y) } ?: return null
        val part = when {
            row.widget.offInSettings && row.toggle.inset(-3f).contains(x, y) -> Part.SETTINGS
            row.widget.canToggle && row.toggle.inset(-3f).contains(x, y) -> Part.TOGGLE
            row.settings.inset(-3f).contains(x, y) -> Part.SETTINGS
            else -> Part.ROW
        }
        return Hit(row.widget, part)
    }

    fun move(offset: Int) {
        if (widgets.isEmpty()) return
        focused = (focused + offset).coerceIn(widgets.indices)
        revealFocus()
    }

    fun scroll(amount: Double) {
        if (!amount.isFinite() || amount == 0.0 || visible == 0) return
        scroll = (scroll + if (amount > 0) -1 else 1).coerceIn(0, scrollLimit)
        focused = focused.coerceIn(scroll, scroll + visible - 1)
    }

    private fun revealFocus() {
        if (visible == 0) return
        scroll = scroll.coerceIn((focused - visible + 1).coerceAtLeast(0), minOf(focused, scrollLimit))
    }

    private companion object {
        const val WIDTH = 250f
        const val HEADER = 30f
        const val SEARCH_HEIGHT = 28f
        const val ROW = 26f
        const val ICON = 16f
        const val MAX_ROWS = 12
    }
}
