package dev.gsm.ui.skija

import dev.gsm.core.config.ChoiceSetting

internal class DropdownPopup(private val options: List<String>, private val currentOption: () -> String) {
    constructor(setting: ChoiceSetting<String>) : this(setting.options, { setting.value })

    private data class Row(val option: String, val box: UiRect)

    private var scroll = 0
    private var visible = 0
    private var focused = options.indexOf(currentOption()).coerceAtLeast(0)
    val focusedOption get() = options.getOrNull(focused) ?: currentOption()
    private var rows = emptyList<Row>()
    private var rowArea = UiRect(0f, 0f, 0f, 0f)
    private val scrollLimit get() = (options.size - visible).coerceAtLeast(0)
    private val opened = System.nanoTime()

    fun draw(draw: UiDraw, anchor: UiRect, screen: UiRect, minWidth: Float = 110f): UiRect {
        val screenRows = ((screen.h - 16) / ROW).toInt().coerceAtLeast(1)
        val previousVisible = visible
        visible = minOf(8, options.size, screenRows)
        scroll = scroll.coerceIn(0, scrollLimit)
        if (previousVisible != visible) revealFocus()
        val box = popupBounds(anchor, screen, maxOf(anchor.w, minWidth), maxOf(1, visible) * ROW + 8)
        rowArea = UiRect(box.x, box.y + 4, box.w, (box.h - 8).coerceAtLeast(0f))
        val rowHeight = minOf(ROW, rowArea.h / maxOf(1, visible))
        draw.faded(screen, UiAnim.appear(opened)) {
            draw.shadow(box)
            draw.panel(box)
            draw.clipped(rowArea) {
                if (visible == 0) draw.text("no options", box.x + 12, rowArea.cy, UiTheme.muted, maxWidth = box.w - 24)
                val selected = currentOption()
                rows = options.drop(scroll).take(visible).mapIndexed { index, option ->
                    val row = UiRect(box.x + 4, rowArea.y + index * rowHeight, (box.w - 8).coerceAtLeast(0f), rowHeight)
                    val current = option == selected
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
                val contentHeight = viewport.h * options.size / visible
                UiScroll.thumbLayout(viewport, contentHeight, viewport.h * scroll / visible,
                    thumbWidth = 2f, minThumbHeight = 0f)?.let {
                    draw.fill(it.thumb, UiTheme.edge, 1f)
                }
            }
        }
        return box
    }

    fun optionAt(x: Float, y: Float): String? =
        if (rowArea.contains(x, y)) rows.lastOrNull { it.box.contains(x, y) }?.option else null

    fun move(offset: Int) {
        if (options.isEmpty()) return
        focused = (focused + offset).coerceIn(options.indices)
        if (visible > 0) revealFocus()
    }

    private fun revealFocus() {
        if (visible == 0 || options.isEmpty()) {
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
