package dev.gsm.ui.skija

import dev.gsm.core.config.ChoiceSetting

internal class DropdownPopup(val setting: ChoiceSetting<String>) {
    private data class Row(val option: String, val box: UiRect)

    private var scroll = 0
    private var visible = 0
    private var focused = setting.options.indexOf(setting.value).coerceAtLeast(0)
    val focusedOption get() = setting.options.getOrNull(focused) ?: setting.value
    private var rows = emptyList<Row>()
    private var rowArea = UiRect(0f, 0f, 0f, 0f)
    private val scrollLimit get() = (setting.options.size - visible).coerceAtLeast(0)

    fun draw(draw: UiDraw, anchor: UiRect, screen: UiRect): UiRect {
        val screenRows = ((screen.h - 16) / ROW).toInt().coerceAtLeast(1)
        val previousVisible = visible
        visible = minOf(8, setting.options.size, screenRows)
        scroll = scroll.coerceIn(0, scrollLimit)
        if (previousVisible != visible) revealFocus()
        val box = popupBounds(anchor, screen, maxOf(anchor.w, 110f), maxOf(1, visible) * ROW + 8)
        rowArea = UiRect(box.x, box.y + 4, box.w, (box.h - 8).coerceAtLeast(0f))
        val rowHeight = minOf(ROW, rowArea.h / maxOf(1, visible))
        draw.shadow(box)
        draw.panel(box)
        draw.clipped(rowArea) {
            if (visible == 0) draw.text("no options", box.x + 12, rowArea.cy, UiTheme.muted, maxWidth = box.w - 24)
            rows = setting.options.drop(scroll).take(visible).mapIndexed { index, option ->
                val row = UiRect(box.x + 4, rowArea.y + index * rowHeight, (box.w - 8).coerceAtLeast(0f), rowHeight)
                val current = option == setting.value
                if (scroll + index == focused || draw.hovered(row)) {
                    draw.fill(row, UiTheme.pressed, UiTheme.controlRadius)
                }
                draw.text(settingOptionLabel(option), row.x + 8, row.cy, if (current) UiTheme.text else UiTheme.secondary, maxWidth = row.w - 30)
                if (current) draw.check(row.right - 12, row.cy, UiTheme.accent)
                Row(option, row)
            }
        }
        if (visible > 0 && scrollLimit > 0) {
            val viewport = rowArea
            val contentHeight = viewport.h * setting.options.size / visible
            UiScroll.thumbLayout(viewport, contentHeight, viewport.h * scroll / visible,
                thumbWidth = 2f, minThumbHeight = 0f)?.let {
                draw.fill(it.thumb, UiTheme.edge, 1f)
            }
        }
        return box
    }

    fun optionAt(x: Float, y: Float): String? =
        if (rowArea.contains(x, y)) rows.lastOrNull { it.box.contains(x, y) }?.option else null

    fun move(offset: Int) {
        if (setting.options.isEmpty()) return
        focused = (focused + offset).coerceIn(setting.options.indices)
        if (visible > 0) revealFocus()
    }

    private fun revealFocus() {
        if (visible == 0 || setting.options.isEmpty()) {
            scroll = 0
            return
        }
        scroll = scroll.coerceIn((focused - visible + 1).coerceAtLeast(0), minOf(focused, scrollLimit))
    }

    fun scroll(amount: Double) {
        if (!amount.isFinite() || amount == 0.0 || visible == 0) return
        val step = if (amount > 0) -1 else 1
        scroll = (scroll + step).coerceIn(0, scrollLimit)
        focused = focused.coerceIn(scroll, scroll + visible - 1)
    }

    private companion object {
        const val ROW = 28f
    }
}
