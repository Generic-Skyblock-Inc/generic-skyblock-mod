package dev.gsm.ui.hud

import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.popupBounds
import kotlin.math.abs

internal enum class HudDockAction(val width: Float) {
    WORLD(136f), FILTER(76f), WIDGETS(28f), GRID(28f), UNDO(28f), RESET(28f), HELP(28f), DONE(54f),
}

internal data class HudToolbarLayout(val bar: UiRect, val controls: Map<HudDockAction, UiRect>) {
    operator fun get(action: HudDockAction) = controls.getValue(action)

    fun actionAt(x: Float, y: Float): HudDockAction? =
        controls.entries.firstOrNull { it.value.contains(x, y) }?.key

    companion object {
        private const val PADDING = 6f
        private const val GAP = 4f

        fun compute(screen: UiRect, hotbarClearance: Float, widgets: List<UiRect> = emptyList()): HudToolbarLayout {
            val margin = minOf(8f, screen.w / 8f, screen.h / 8f)
            val area = screen.inset(margin)
            val padding = minOf(PADDING, area.w / 6f, area.h / 12f)
            val gap = minOf(GAP, area.h / 18f)
            val available = area.w - padding * 2
            val worldWidth = minOf(HudDockAction.WORLD.width, maxOf(96f, available - HudDockAction.FILTER.width - gap))
            val controlsByGroup = HudDockAction.entries.map { action ->
                action to minOf(if (action == HudDockAction.WORLD) worldWidth else action.width, available)
            }
            val filters = controlsByGroup.take(2)
            val tools = controlsByGroup.drop(2)
            val rows = when {
                rowWidth(controlsByGroup, gap) <= available -> listOf(controlsByGroup)
                rowWidth(filters, gap) <= available && rowWidth(tools, gap) <= available -> listOf(filters, tools)
                else -> wrap(controlsByGroup, available, gap)
            }

            val height = minOf(28f, (area.h - padding * 2 - gap * (rows.size - 1)) / rows.size)
            val barWidth = rows.maxOf { rowWidth(it, gap) } + padding * 2
            val barHeight = padding * 2 + height * rows.size + gap * (rows.size - 1)
            val bar = dockBounds(area, barWidth, barHeight, screen.bottom - hotbarClearance, widgets)
            val controls = buildMap {
                rows.forEachIndexed { index, row ->
                    var x = bar.cx - rowWidth(row, gap) / 2f
                    val y = bar.y + padding + index * (height + gap)
                    for ((action, width) in row) {
                        put(action, UiRect(x, y, width, height))
                        x += width + gap
                    }
                }
            }
            return HudToolbarLayout(bar, controls)
        }

        private fun wrap(controls: List<Pair<HudDockAction, Float>>, available: Float, gap: Float): List<List<Pair<HudDockAction, Float>>> {
            val rows = mutableListOf(mutableListOf<Pair<HudDockAction, Float>>())
            for (control in controls) {
                val row = rows.last()
                if (row.isNotEmpty() && rowWidth(row, gap) + gap + control.second > available) rows.add(mutableListOf())
                rows.last().add(control)
            }
            return rows
        }

        private fun rowWidth(row: List<Pair<HudDockAction, Float>>, gap: Float) =
            row.fold(0f) { width, control -> width + control.second } + gap * (row.size - 1).coerceAtLeast(0)

        private fun dockBounds(area: UiRect, width: Float, height: Float, preferredBottom: Float, widgets: List<UiRect>): UiRect {
            val bottomY = (preferredBottom - height).coerceIn(area.y, maxOf(area.y, area.bottom - height))
            val centerX = area.cx - width / 2f
            val preferred = UiRect(centerX, bottomY, width, height)
            if (widgets.none(preferred::intersects)) return preferred
            val candidates = listOf(
                preferred.copy(x = area.x), preferred.copy(x = area.right - width),
                preferred.copy(y = area.y), preferred.copy(x = area.x, y = area.y),
                preferred.copy(x = area.right - width, y = area.y),
            )
            candidates.firstOrNull { box -> widgets.none(box::intersects) }?.let { return it }
            freePanel(area, preferred, widgets)?.let { return it }
            return (listOf(preferred) + candidates).minBy { box -> widgets.count(box::intersects) }
        }
    }
}

internal enum class HudInspectorAction(val width: Float) {
    SMALLER(22f), LARGER(22f), RESET(22f), TOGGLE(32f), SETTINGS(22f),
}

internal data class HudInspectorLayout(
    val panel: UiRect,
    val info: UiRect,
    val controls: Map<HudInspectorAction, UiRect>,
) {
    fun actionAt(x: Float, y: Float): HudInspectorAction? =
        controls.entries.firstOrNull { it.value.contains(x, y) }?.key

    companion object {
        private const val GAP = 8f
        private const val PADDING = 6f
        private const val CONTROL_GAP = 3f

        fun compute(screen: UiRect, widget: UiRect, dock: UiRect, otherWidgets: List<UiRect>, toggleable: Boolean): HudInspectorLayout? {
            val area = screen.inset(GAP)
            val actions = HudInspectorAction.entries.filter { toggleable || it != HudInspectorAction.TOGGLE }
            val controlsWidth = actions.fold(0f) { width, action -> width + action.width } + CONTROL_GAP * (actions.size - 1)
            for (width in listOf(minOf(256f, area.w), minOf(146f, area.w)).distinct()) {
                val compact = width - controlsWidth - PADDING * 3 < 94f
                val height = if (compact) 68f else 44f
                if (width < controlsWidth + PADDING * 2 || area.h < height) continue

                val centeredX = (widget.cx - width / 2f).coerceIn(area.x, area.right - width)
                val centeredY = (widget.cy - height / 2f).coerceIn(area.y, area.bottom - height)
                val below = UiRect(centeredX, widget.bottom + GAP, width, height)
                val blockers = listOf(dock, widget) + otherWidgets
                val candidates = listOf(
                    UiRect(centeredX, widget.y - height - GAP, width, height),
                    below,
                    UiRect(widget.right + GAP, centeredY, width, height),
                    UiRect(widget.x - width - GAP, centeredY, width, height),
                )
                val panel = candidates.firstOrNull { box ->
                    box.x >= area.x && box.right <= area.right && box.y >= area.y && box.bottom <= area.bottom &&
                        blockers.none { box.intersects(it.inset(-4f)) }
                } ?: freePanel(area, below, blockers) ?: continue

                val controlsX = panel.right - PADDING - controlsWidth
                val controlsY = if (compact) panel.bottom - PADDING - 26f else panel.cy - 13f
                var x = controlsX
                val controls = actions.associateWith { action ->
                    UiRect(x, controlsY, action.width, 26f).also { x += action.width + CONTROL_GAP }
                }
                val info = if (compact) UiRect(panel.x + 10f, panel.y, panel.w - 20f, controlsY - panel.y)
                    else UiRect(panel.x + 10f, panel.y, controlsX - panel.x - 16f, panel.h)

                return HudInspectorLayout(panel, info, controls)
            }
            return null
        }
    }
}

private fun freePanel(area: UiRect, preferred: UiRect, widgets: List<UiRect>): UiRect? {
    val maxY = area.bottom - preferred.h
    if (maxY < area.y || preferred.w > area.w) return null
    val obstacles = widgets.map { it.inset(-4f) }.sortedBy { it.x }
    val rows = (listOf(area.y, maxY, preferred.y.coerceIn(area.y, maxY)) +
        obstacles.flatMap { listOf(it.y - preferred.h, it.bottom) })
        .filter { it in area.y..maxY }
        .distinct().sortedBy { abs(it - preferred.y) }
    for (y in rows) {
        var left = area.x
        var nearest: Float? = null
        fun consider(right: Float) {
            if (right - left < preferred.w) return
            val x = preferred.x.coerceIn(left, right - preferred.w)
            if (nearest == null || abs(x - preferred.x) < abs(checkNotNull(nearest) - preferred.x)) nearest = x
        }
        for (obstacle in obstacles) {
            if (obstacle.y >= y + preferred.h || obstacle.bottom <= y) continue
            consider(minOf(obstacle.x, area.right))
            left = maxOf(left, obstacle.right)
            if (left + preferred.w > area.right) break
        }
        consider(area.right)
        nearest?.let { return preferred.copy(x = it, y = y) }
    }
    return null
}

internal fun hudEditorTooltipBounds(
    screen: UiRect,
    owner: UiRect,
    anchor: UiRect,
    width: Float,
    obstacles: List<UiRect>,
): UiRect? {
    val area = screen.inset(6f)
    val height = 26f
    if (width > area.w || height > area.h) return null
    val x = (anchor.cx - width / 2f).coerceIn(area.x, area.right - width)
    val y = (anchor.cy - height / 2f).coerceIn(area.y, area.bottom - height)
    val gap = 5f
    return listOf(
        UiRect(x, owner.y - height - gap, width, height),
        UiRect(x, owner.bottom + gap, width, height),
        UiRect(owner.right + gap, y, width, height),
        UiRect(owner.x - width - gap, y, width, height),
    ).firstOrNull { box ->
        box.x >= area.x && box.right <= area.right && box.y >= area.y && box.bottom <= area.bottom &&
            obstacles.none(box::intersects)
    }
}

internal fun hudEditorPopupArea(screen: UiRect, dock: UiRect): UiRect {
    val above = dock.y - screen.y
    val below = screen.bottom - dock.bottom
    return if (above >= below) screen.copy(h = above) else screen.copy(y = dock.bottom, h = below)
}

internal fun hudEditorPopupAnchor(dock: UiRect, control: UiRect) =
    UiRect(control.x, dock.y, control.w, dock.h)

internal data class HudShortcutsLayout(val box: UiRect, val columns: Int, val rows: Int, val spacing: Float) {
    val capacity get() = rows * columns

    fun cell(index: Int): UiRect {
        val width = (box.w - 16f) / columns
        return UiRect(box.x + 8f + (index / rows) * width, box.y + 8f + (index % rows) * spacing, width, spacing)
    }

    companion object {
        fun compute(anchor: UiRect, area: UiRect, count: Int): HudShortcutsLayout {
            val columns = if (area.w >= 392f) 2 else 1
            val rows = minOf((count + columns - 1) / columns, ((area.h - 28f) / 21f).toInt().coerceAtLeast(1))
            val box = popupBounds(anchor, area, if (columns == 2) 380f else 220f, rows * 21f + 16f)
            return HudShortcutsLayout(box, columns, rows, ((box.h - 16f) / rows).coerceIn(0f, 21f))
        }
    }
}
