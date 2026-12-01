package dev.gsm.ui.hud

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.config.HudBounds
import dev.gsm.core.config.HudElementSetting
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.screen.GsmConfigScreen
import dev.gsm.ui.screen.GsmSkijaScreen
import dev.gsm.ui.skija.Direction
import dev.gsm.ui.skija.DropdownPopup
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiHint
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.nowMs
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import java.util.Locale
import kotlin.math.roundToInt

class GsmHudEditorScreen(parent: Screen? = null, focus: HudElementSetting? = null) : GsmSkijaScreen("hud editor", parent) {
    override fun uiScale() = minecraft.window.guiScale.toFloat()
    override val backgroundScrim get() = 0x36090A0C

    private data class Drag(
        val setting: HudElementSetting,
        val initial: HudBounds,
        val start: HudRect,
        val x: Float,
        val y: Float,
        val toolbar: HudToolbarLayout,
    )
    private data class BoundsEdit(val before: HudBounds, val after: HudBounds)

    private var selected = focus
    private var lastClickedWidget: HudElementSetting? = null
    private var dragging: Drag? = null
    private var snap: HudSnap? = null
    private var enabledOnly = rememberedEnabledOnly
    private var islandFilter = rememberedIslandFilter
    private val islandsByLabel = hudEditorIslands(HudManager.registeredWidgets).associateBy { it.displayName.lowercase() }
    private var islandDropdown: DropdownPopup? = null
    private var islandPopupBox: UiRect? = null
    private var shortcutsOpen = false
    private var shortcutsBox: UiRect? = null
    private var shortcutsOffset = 0
    private var shortcutsCapacity = shortcuts.size
    private var dockOpacity = 1f
    private var gridVisible = false

    private val popupOpen get() = islandDropdown != null || shortcutsOpen
    private var placements = emptyList<HudManager.Placement>()
    private val undo = ArrayDeque<Map<HudElementSetting, BoundsEdit>>()
    private var saveAt: Long? = null
    private var saveFailedUntil: Long? = null

    init {
        HudManager.registeredWidgets.firstOrNull { it.setting === focus }?.let { widget ->
            if (!widget.feature.enabled) enabledOnly = false
            if (!widget.matchesEditorFilters(enabledOnly = false, islandFilter)) islandFilter = null
        }
    }

    override fun extractUnderUi(graphics: GuiGraphicsExtractor) {
        val style = HudManager.style()
        val viewport = viewport()
        val drag = dragging
        val measured = HudManager.placements(viewport, preview = true, style, enabledOnly, islandFilter)
        if (drag != null) {
            val index = measured.indexOfFirst { drag.setting === it.widget.setting && drag.initial == it.bounds }
            if (index >= 0) {
                val placement = measured[index]
                measured[index] = placement.copy(rect = HudLayoutMath.clamp(placement.rect.copy(x = drag.start.x, y = drag.start.y), viewport))
            }
        }
        placements = HudManager.arrangePreview(measured, viewport, minecraft.window.guiScale, drag?.setting)
        HudManager.drawPlacements(graphics, placements, font, style, preview = true, selected = active())
    }

    internal override fun draw(draw: UiDraw, seconds: Float) {
        draw(draw, seconds, screenRect(), chromeScale())
    }

    internal fun draw(draw: UiDraw, seconds: Float, screen: UiRect, chromeScale: Float) {
        val chromeScreen = screen.scaled(1f / chromeScale)
        val toolbar = dragging?.toolbar ?: toolbarLayout(screen, chromeScale)
        val selectedPlacement = active()
        val inspector = inspectorLayout(chromeScreen, toolbar, chromeScale, selectedPlacement)
        val x = draw.mouseX / chromeScale
        val y = draw.mouseY / chromeScale
        val hovered = if (dragging == null && !popupOpen && !onChrome(x, y, toolbar, inspector)) {
            at(draw.mouseX, draw.mouseY)
        } else null

        if (gridVisible) drawGrid(draw, screen)
        drawGuides(draw, screen)
        if (hovered != null && hovered !== selectedPlacement) {
            drawWidgetFrame(draw, hovered.rect.uiRect(), selected = false)
        }
        if (selectedPlacement != null) {
            drawWidgetFrame(draw, selectedPlacement.rect.uiRect(), selected = true)
        }
        if (placements.isEmpty()) {
            val empty = if (enabledOnly && HudManager.registeredWidgets.isNotEmpty()) "no enabled hud widgets" else "no hud widgets"
            draw.centered(empty, screen, UiTheme.text)
        }

        val dragged = selectedPlacement?.takeIf { dragging != null }?.rect?.uiRect()
        val dock = toolbar.bar.scaled(chromeScale)
        val overDock = dragged?.intersects(dock) == true
        val nearDock = dragged?.intersects(dock.inset(-24f)) == true
        val dockTarget = if (nearDock) 0f else 1f
        dockOpacity = if (overDock) 0f else UiAnim.approach(dockOpacity, dockTarget, seconds, rate = 24f)

        draw.canvas.save()
        try {
            draw.canvas.scale(chromeScale, chromeScale)
            val chrome = draw.scaled(chromeScale)
            chrome.withHoverSuppressed(popupOpen || dragging != null) {
                if (dockOpacity > 0f) {
                    if (dockOpacity < 1f) chrome.canvas.saveLayerAlpha(toolbar.bar.inset(-24f).rect, (dockOpacity * 255).roundToInt())
                    try {
                        drawToolbar(chrome, toolbar)
                    } finally {
                        if (dockOpacity < 1f) chrome.canvas.restore()
                    }
                }
                if (inspector != null && selectedPlacement != null) drawInspector(chrome, inspector, selectedPlacement)
            }
            drawSaveFailure(chrome, chromeScreen, toolbar)
            if (popupOpen) drawPopup(chrome, chromeScreen, toolbar)
            else if (dragging == null) drawControlTooltip(chrome, chromeScreen, toolbar, inspector)
        } finally {
            draw.canvas.restore()
        }
    }

    private fun drawGrid(draw: UiDraw, screen: UiRect) {
        var x = gridStep
        while (x < screen.w) {
            draw.rule(x, 0f, screen.h, GRID_COLOR)
            x += gridStep
        }
        var y = gridStep
        while (y < screen.h) {
            draw.divider(0f, screen.w, y, GRID_COLOR)
            y += gridStep
        }
    }

    private fun drawGuides(draw: UiDraw, screen: UiRect) {
        val aligned = snap ?: return
        val guide = UiTheme.accent(0x92)
        val mark = UiTheme.accent(0xDD)
        aligned.guideX?.let { x ->
            draw.rule(x, 0f, screen.h, guide)
            draw.circle(x, aligned.rect.y + aligned.rect.height / 2f, 1.6f, mark)
        }
        aligned.guideY?.let { y ->
            draw.divider(0f, screen.w, y, guide)
            draw.circle(aligned.rect.x + aligned.rect.width / 2f, y, 1.6f, mark)
        }
    }

    private fun drawWidgetFrame(draw: UiDraw, rect: UiRect, selected: Boolean) {
        val frame = rect.inset(-3f)
        draw.fill(frame, if (selected) UiTheme.accent(0x19) else 0x15090A0C, UiTheme.markRadius)
        draw.border(frame, if (selected) UiTheme.accent(0xB8) else UiTheme.secondary, UiTheme.markRadius)
        if (!selected) return
        val length = minOf(6f, frame.w / 3f, frame.h / 3f)
        for (x in listOf(frame.x + 1f, frame.right - 1f)) {
            val endX = x + if (x < frame.cx) length else -length
            for (y in listOf(frame.y + 1f, frame.bottom - 1f)) {
                val endY = y + if (y < frame.cy) length else -length
                draw.line(x, y, endX, y, UiTheme.accent)
                draw.line(x, y, x, endY, UiTheme.accent)
            }
        }
    }

    private fun drawToolbar(draw: UiDraw, toolbar: HudToolbarLayout) {
        draw.shadow(toolbar.bar)
        draw.panel(toolbar.bar, UiTheme.panel)
        for ((action, box) in toolbar.controls) {
            when (action) {
                HudDockAction.ISLAND -> {
                    draw.face(box, active = islandDropdown != null)
                    if (box.w >= 18f) draw.chevron(box.right - 10f, box.cy, Direction.DOWN)
                    draw.text(islandFilterLabel(), box.x + 9f, box.cy, maxWidth = box.w - 27f)
                }
                HudDockAction.FILTER -> draw.button(box, if (enabledOnly) "enabled" else "all huds", active = enabledOnly)
                HudDockAction.GRID -> drawIconButton(draw, box, UiIcon.GRID, active = gridVisible)
                HudDockAction.UNDO -> drawIconButton(draw, box, UiIcon.UNDO, enabled = undo.isNotEmpty())
                HudDockAction.RESET -> drawIconButton(draw, box, UiIcon.RESET)
                HudDockAction.HELP -> draw.button(box, "?", active = shortcutsOpen)
                HudDockAction.DONE -> draw.primaryButton(box, "done")
            }
        }
    }

    private fun drawIconButton(draw: UiDraw, box: UiRect, icon: UiIcon, active: Boolean = false, enabled: Boolean = true) {
        draw.face(box, active)
        val color = when {
            !enabled -> UiTheme.muted
            active -> UiTheme.accent
            draw.hovered(box) -> UiTheme.text
            else -> UiTheme.secondary
        }
        draw.icon(icon, box.cx, box.cy, color, minOf(15f, box.h, box.w))
    }

    private fun drawInspector(draw: UiDraw, layout: HudInspectorLayout, placement: HudManager.Placement) {
        draw.shadow(layout.panel)
        draw.panel(layout.panel, UiTheme.panel)
        val enabled = placement.widget.feature.enabled
        val info = layout.info
        draw.text(placementName(placement), info.x, info.cy - 8f, if (enabled) UiTheme.text else UiTheme.secondary,
            maxWidth = info.w, strong = true)
        draw.text(placementDetail(placement), info.x, info.cy + 8f, UiTheme.muted, UiTheme.smallSize, info.w, mono = true)
        for ((action, box) in layout.controls) {
            when (action) {
                HudInspectorAction.SMALLER -> draw.button(box, "−")
                HudInspectorAction.LARGER -> draw.button(box, "+")
                HudInspectorAction.TOGGLE -> draw.button(box, if (enabled) "on" else "off", active = enabled)
                HudInspectorAction.SETTINGS -> drawIconButton(draw, box, UiIcon.SETTINGS)
            }
        }
    }

    private fun drawControlTooltip(draw: UiDraw, screen: UiRect, toolbar: HudToolbarLayout, inspector: HudInspectorLayout?) {
        val dockAction = toolbar.actionAt(draw.mouseX, draw.mouseY)
        val widgetAction = inspector?.actionAt(draw.mouseX, draw.mouseY)
        val label = when (dockAction) {
            HudDockAction.ISLAND -> islandFilterLabel().takeIf {
                SkijaFonts.measureWidth(it, UiTheme.bodySize) > toolbar[HudDockAction.ISLAND].w - 27f
            }
            HudDockAction.FILTER -> if (enabledOnly) "show all widgets" else "show enabled widgets"
            HudDockAction.GRID -> "toggle grid"
            HudDockAction.UNDO -> "undo"
            HudDockAction.RESET -> if (islandFilter == null) "reset all widgets" else "reset visible widgets"
            HudDockAction.HELP -> "shortcuts"
            HudDockAction.DONE, null -> when (widgetAction) {
                HudInspectorAction.SMALLER -> "scale down"
                HudInspectorAction.LARGER -> "scale up"
                HudInspectorAction.TOGGLE -> "toggle widget"
                HudInspectorAction.SETTINGS -> "settings"
                null -> null
            }
        } ?: return
        val owner = if (dockAction != null) toolbar.bar else inspector?.panel ?: return
        val anchor = dockAction?.let { toolbar[it] } ?: inspector?.controls?.get(widgetAction) ?: return
        val width = SkijaFonts.measureWidth(label, UiTheme.smallSize) + 20f
        val bounds = hudEditorTooltipBounds(screen, owner, anchor, width, listOfNotNull(toolbar.bar, inspector?.panel)) ?: return
        draw.panel(bounds, UiTheme.popup, UiTheme.controlRadius)
        draw.centered(label, bounds, UiTheme.secondary, UiTheme.smallSize)
    }

    private fun drawSaveFailure(draw: UiDraw, screen: UiRect, toolbar: HudToolbarLayout) {
        if (saveFailedUntil?.let { nowMs() < it } != true) return
        val width = minOf(screen.w, 190f)
        val y = if (toolbar.bar.y >= 36f) 8f else (screen.bottom - 34f).coerceAtLeast(0f)
        val notice = UiRect(screen.cx - width / 2f, y, width, 26f)
        draw.panel(notice)
        draw.centered(saveFailure, notice, UiTheme.error, UiTheme.smallSize)
    }

    private fun drawPopup(draw: UiDraw, screen: UiRect, toolbar: HudToolbarLayout) {
        val area = hudEditorPopupArea(screen, toolbar.bar)
        islandDropdown?.let { popup ->
            val anchor = hudEditorPopupAnchor(toolbar.bar, toolbar[HudDockAction.ISLAND])
            islandPopupBox = popup.draw(draw, anchor, area, minWidth = ISLAND_POPUP_WIDTH)
        }
        if (!shortcutsOpen) return
        val anchor = hudEditorPopupAnchor(toolbar.bar, toolbar[HudDockAction.HELP])
        val layout = HudShortcutsLayout.compute(anchor, area, shortcuts.size)
        shortcutsBox = layout.box
        shortcutsCapacity = layout.capacity
        scrollShortcuts(0)
        draw.shadow(layout.box)
        draw.panel(layout.box)
        draw.clipped(layout.box, UiTheme.panelRadius) {
            if (layout.columns == 2) draw.rule(layout.box.cx, layout.box.y + 10f, layout.box.bottom - 10f)
            val rows = layout.box.inset(8f)
            UiScroll.thumbLayout(rows, rows.h * shortcuts.size / layout.capacity, rows.h * shortcutsOffset / layout.capacity,
                thumbWidth = 2f, rightInset = 0f)?.let { draw.fill(it.thumb, UiTheme.edge, 1f) }
            shortcuts.drop(shortcutsOffset).take(layout.capacity).forEachIndexed { index, hint ->
                val cell = layout.cell(index)
                val keyWidth = minOf(SkijaFonts.measureWidth(hint.input, UiTheme.smallSize, mono = true) + 12f, cell.w * .6f)
                val key = UiRect(cell.x + 4f, cell.cy - 8f, keyWidth, 16f)
                draw.fill(key, UiTheme.pressed, UiTheme.markRadius)
                draw.centered(hint.input, key, UiTheme.text, UiTheme.smallSize, mono = true)
                draw.text(hint.effect, key.right + 8f, cell.cy, UiTheme.secondary, UiTheme.smallSize,
                    cell.right - key.right - 12f)
            }
        }
    }

    private fun placementName(placement: HudManager.Placement): String {
        val feature = placement.widget.feature
        val name = if (feature.settings.count { it is HudElementSetting } > 1) placement.widget.setting.name else feature.name
        return name.lowercase().trimEnd('.')
    }

    private fun placementDetail(placement: HudManager.Placement): String {
        val scaleText = String.format(Locale.ROOT, "%.2f", placement.scale).trimEnd('0').trimEnd('.')
        return "${placement.rect.x.roundToInt()}, ${placement.rect.y.roundToInt()}  ${scaleText}x"
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (dragging != null) return true
        val previousWidget = lastClickedWidget
        lastClickedWidget = null
        val x = event.x().toFloat()
        val y = event.y().toFloat()
        islandDropdown?.let { popup ->
            val scale = chromeScale()
            val popupX = x / scale
            val popupY = y / scale
            if (islandPopupBox?.contains(popupX, popupY) != true) closeIslandDropdown()
            else if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                popup.optionAt(popupX, popupY)?.let(::chooseIsland)
            }
            return true
        }
        val scale = chromeScale()
        val chromeX = x / scale
        val chromeY = y / scale
        val screen = screenRect()
        val toolbar = toolbarLayout(screen, scale)
        val placement = active()
        val inspector = inspectorLayout(screen.scaled(1f / scale), toolbar, scale, placement)
        if (shortcutsOpen) {
            if (shortcutsBox?.contains(chromeX, chromeY) != true) closeShortcuts()
            return true
        }

        val hit = at(x, y)
        if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            if (onChrome(chromeX, chromeY, toolbar, inspector) || hit == null) return false
            toggleWidget(hit)
            return true
        }
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val action = toolbar.actionAt(chromeX, chromeY)
        val widgetAction = inspector?.actionAt(chromeX, chromeY)
        when {
            action != null -> activateDock(action)
            widgetAction != null && placement != null -> activateInspector(widgetAction, placement)
            onChrome(chromeX, chromeY, toolbar, inspector) -> Unit
            hit != null && doubleClick && previousWidget === hit.widget.setting -> openSettings(hit)
            hit != null -> {
                val setting = hit.widget.setting
                lastClickedWidget = setting
                selected = setting
                dragging = Drag(setting, setting.bounds, hit.rect, x - hit.rect.x, y - hit.rect.y, toolbar)
            }
            else -> clearSelection()
        }
        return true
    }

    private fun activateDock(action: HudDockAction) {
        when (action) {
            HudDockAction.ISLAND -> openIslandDropdown()
            HudDockAction.FILTER -> setEnabledOnly(!enabledOnly)
            HudDockAction.GRID -> toggleGrid()
            HudDockAction.UNDO -> undoBounds()
            HudDockAction.RESET -> reset(editableSettings())
            HudDockAction.HELP -> openShortcuts()
            HudDockAction.DONE -> onClose()
        }
    }

    private fun activateInspector(action: HudInspectorAction, placement: HudManager.Placement) {
        when (action) {
            HudInspectorAction.SMALLER -> scaleWidget(placement, -.1f)
            HudInspectorAction.LARGER -> scaleWidget(placement, .1f)
            HudInspectorAction.TOGGLE -> toggleWidget(placement)
            HudInspectorAction.SETTINGS -> openSettings(placement)
        }
    }

    private fun openSettings(placement: HudManager.Placement) {
        minecraft.gui.setScreen(GsmConfigScreen(this, placement.widget.feature))
    }

    private fun toggleWidget(placement: HudManager.Placement) {
        selected = placement.widget.setting
        val feature = placement.widget.feature
        if (!feature.toggleable) return
        feature.enabled = !feature.enabled
        saveAt = nowMs()
        flushSave()
        if (enabledOnly && !feature.enabled) setEnabledOnly(true)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val drag = dragging ?: return false
        val placement = active() ?: return false
        val x = event.x().toFloat() - drag.x
        val y = event.y().toFloat() - drag.y
        if (event.hasShiftDown() && x == drag.start.x && y == drag.start.y) {
            setBounds(drag.setting, drag.initial)
            snap = null
            return true
        }
        if (x == drag.start.x && y == drag.start.y && drag.setting.bounds == drag.initial) return true
        val rect = placement.rect.copy(x = x, y = y)
        val viewport = viewport()
        snap = if (event.hasShiftDown()) null else HudLayoutMath.snap(
            rect, viewport, placements.filterNot { it === placement }.map { it.rect },
            grid = gridStep.takeIf { gridVisible },
        )
        val bounds = drag.setting.bounds
        val size = HudSize(bounds.width, bounds.height)
        setBounds(drag.setting, HudLayoutMath.reanchor(snap?.rect ?: rect, size, bounds.scale, viewport))
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT || dragging == null) return false
        finishDrag()
        flushSave()
        return true
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        islandDropdown?.let { popup ->
            val scale = chromeScale()
            if (islandPopupBox?.contains(x.toFloat() / scale, y.toFloat() / scale) == true) popup.scroll(scrollY)
            return true
        }
        val scale = chromeScale()
        val chromeX = x.toFloat() / scale
        val chromeY = y.toFloat() / scale
        if (shortcutsOpen) {
            if (shortcutsBox?.contains(chromeX, chromeY) == true && scrollY != 0.0) {
                scrollShortcuts(if (scrollY > 0) -1 else 1)
            }
            return true
        }
        if (!scrollY.isFinite() || scrollY == 0.0 || dragging != null) return false
        val screen = screenRect()
        val toolbar = toolbarLayout(screen, scale)
        val selectedPlacement = active()
        val inspector = inspectorLayout(screen.scaled(1f / scale), toolbar, scale, selectedPlacement)
        if (onChrome(chromeX, chromeY, toolbar, inspector)) return false
        val placement = at(x.toFloat(), y.toFloat()) ?: selectedPlacement ?: return false
        scaleWidget(placement, scrollY.toFloat() * .1f)
        return true
    }

    private fun scaleWidget(placement: HudManager.Placement, change: Float) {
        val entry = placement.widget.setting
        selected = entry
        val bounds = entry.bounds
        val scale = (bounds.scale + change).coerceIn(.5f, 3f)
        if (scale == bounds.scale) return
        val resolved = HudLayoutMath.resolve(placement.layoutBounds(bounds), placement.size, viewport())
        val shown = currentRect(placement, bounds)
        val current = if (resolved == shown) bounds else position(placement, bounds, shown)
        editBounds(entry, current.copy(scale = scale))
    }

    override fun keyReleased(event: KeyEvent): Boolean {
        if (popupOpen) return true
        if (event.key() != InputConstants.KEY_G) return super.keyReleased(event)
        toggleGrid()
        return true
    }

    private fun toggleGrid() {
        gridVisible = !gridVisible
        snap = null
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        islandDropdown?.let { popup ->
            when {
                event.isEscape -> closeIslandDropdown()
                event.isConfirmation -> chooseIsland(popup.focusedOption)
                event.key() == InputConstants.KEY_UP -> popup.move(-1)
                event.key() == InputConstants.KEY_DOWN -> popup.move(1)
            }
            return true
        }
        if (shortcutsOpen) {
            when {
                event.isEscape || event.key() == InputConstants.KEY_H -> closeShortcuts()
                event.key() == InputConstants.KEY_UP -> scrollShortcuts(-1)
                event.key() == InputConstants.KEY_DOWN -> scrollShortcuts(1)
            }
            return true
        }
        if (dragging != null) return if (event.isEscape) {
            val drag = checkNotNull(dragging)
            setBounds(drag.setting, drag.initial)
            finishDrag()
            true
        } else false
        if (event.hasControlDownWithQuirk() && event.key() == InputConstants.KEY_Z) {
            undoBounds()
            return true
        }
        if (event.key() == InputConstants.KEY_F) {
            setEnabledOnly(!enabledOnly)
            return true
        }
        if (event.key() == InputConstants.KEY_H) {
            openShortcuts()
            return true
        }
        if (event.key() == InputConstants.KEY_I) {
            openIslandDropdown()
            return true
        }
        if (event.key() == InputConstants.KEY_R && event.hasShiftDown()) {
            reset(visibleSettings())
            return true
        }
        val placement = active()
        if (placement != null) {
            if (event.key() == InputConstants.KEY_R) {
                reset(listOf(placement.widget.setting))
                return true
            }
            val offset = when (event.key()) {
                InputConstants.KEY_LEFT -> -1f to 0f
                InputConstants.KEY_RIGHT -> 1f to 0f
                InputConstants.KEY_UP -> 0f to -1f
                InputConstants.KEY_DOWN -> 0f to 1f
                else -> null
            }
            if (offset != null) {
                val entry = placement.widget.setting
                val bounds = entry.bounds
                val current = currentRect(placement, bounds)
                val step = if (event.hasShiftDown()) 5f else 1f
                val moved = HudLayoutMath.clamp(current.copy(x = current.x + offset.first * step, y = current.y + offset.second * step), viewport())
                if (moved != current) editBounds(entry, position(placement, bounds, moved))
                return true
            }
        }
        return super.keyPressed(event)
    }

    override fun tick() {
        if (dragging != null && !minecraft.isWindowActive) {
            finishDrag()
            flushSave()
        }
        if (dragging == null && saveAt?.let { nowMs() >= it } == true) flushSave()
    }

    override fun onClose() {
        flushSave()
        super.onClose()
    }

    override fun removed() {
        finishDrag()
        flushSave()
        if (saveFailedUntil?.let { nowMs() < it } == true) {
            minecraft.gui.hud.setOverlayMessage(Component.literal(saveFailure), false)
        }
        super.removed()
    }

    private fun setEnabledOnly(value: Boolean) {
        enabledOnly = value
        rememberedEnabledOnly = value
        applyFilters()
    }

    private fun openShortcuts() {
        shortcutsOffset = 0
        shortcutsOpen = true
    }

    private fun closeShortcuts() {
        shortcutsBox = null
        shortcutsOpen = false
    }

    private fun scrollShortcuts(rows: Int) {
        shortcutsOffset = (shortcutsOffset + rows).coerceIn(0, (shortcuts.size - shortcutsCapacity).coerceAtLeast(0))
    }

    private fun islandFilterLabel() = islandFilter?.displayName?.lowercase() ?: ALL_ISLANDS

    private fun openIslandDropdown() {
        islandDropdown = DropdownPopup(listOf(ALL_ISLANDS) + islandsByLabel.keys, ::islandFilterLabel)
    }

    private fun closeIslandDropdown() {
        islandDropdown = null
        islandPopupBox = null
    }

    private fun chooseIsland(option: String) {
        closeIslandDropdown()
        islandFilter = islandsByLabel[option]
        rememberedIslandFilter = islandFilter
        applyFilters()
    }

    private fun applyFilters() {
        val widget = active()?.widget ?: HudManager.registeredWidgets.firstOrNull { it.setting === selected }
        if (widget != null && !widget.matchesEditorFilters(enabledOnly, islandFilter)) {
            finishDrag()
            clearSelection()
        }
        placements = placements.filter { it.widget.matchesEditorFilters(enabledOnly, islandFilter) }
    }

    private fun clearSelection() {
        selected = null
        dragging = null
        snap = null
    }

    private fun finishDrag() {
        val drag = dragging ?: return
        if (drag.initial != drag.setting.bounds) {
            lastClickedWidget = null
            remember(mapOf(drag.setting to drag.initial))
        }
        snap = null
        dragging = null
    }

    private fun editableSettings() =
        if (islandFilter == null) HudManager.registeredWidgets.map { it.setting } else visibleSettings()

    private fun visibleSettings() = HudManager.registeredWidgets
        .filter { it.matchesEditorFilters(enabledOnly, islandFilter) }
        .map { it.setting }

    private fun undoBounds() {
        val allowed = if (islandFilter == null) null else editableSettings().toSet()
        for (index in undo.lastIndex downTo 0) {
            val edits = undo[index]
            val visible = if (allowed == null) edits else edits.filterKeys { it in allowed }
            if (visible.isEmpty()) continue
            if (visible.size == edits.size) undo.removeAt(index) else undo[index] = edits - visible.keys
            if (visible.all { (setting, edit) -> setting.bounds == edit.after }) {
                visible.forEach { (setting, edit) -> setBounds(setting, edit.before) }
                return
            }
        }
    }

    private fun reset(settings: List<HudElementSetting>) {
        val previous = settings.filter { it.bounds != it.defaultValue }.associateWith { it.bounds }
        if (previous.isEmpty()) return
        previous.keys.forEach { setBounds(it, it.defaultValue) }
        remember(previous)
        flushSave()
    }

    private fun editBounds(setting: HudElementSetting, bounds: HudBounds) {
        val previous = setting.bounds
        if (previous == bounds) return
        setBounds(setting, bounds)
        remember(mapOf(setting to previous))
    }

    private fun remember(bounds: Map<HudElementSetting, HudBounds>) {
        if (undo.size == UNDO_LIMIT) undo.removeFirst()
        undo.addLast(bounds.mapValues { (setting, before) -> BoundsEdit(before, setting.bounds) })
    }

    private fun setBounds(setting: HudElementSetting, bounds: HudBounds) {
        if (setting.bounds == bounds) return
        setting.bounds = bounds
        saveAt = nowMs() + 400
    }

    private fun flushSave() {
        if (saveAt == null) return
        saveAt = null
        saveFailedUntil = if (saveConfig()) null else nowMs() + 3_000
    }

    private fun currentRect(placement: HudManager.Placement, bounds: HudBounds): HudRect =
        if (placement.bounds == bounds) placement.rect else HudLayoutMath.resolve(placement.layoutBounds(bounds), placement.size, viewport())

    private fun position(placement: HudManager.Placement, bounds: HudBounds, rect: HudRect): HudBounds {
        val moved = HudLayoutMath.move(placement.layoutBounds(bounds), placement.size, viewport(), rect.x, rect.y)
        return bounds.copy(x = moved.x, y = moved.y)
    }

    override fun resize(width: Int, height: Int) {
        finishDrag()
        closeIslandDropdown()
        closeShortcuts()
        dockOpacity = 1f
        placements = emptyList()
        super.resize(width, height)
    }

    private fun chromeScale() = menuScale() / minecraft.window.guiScale.coerceAtLeast(1)
    private fun screenRect() = UiRect(0f, 0f, width.toFloat(), height.toFloat())
    internal fun toolbarLayout(screen: UiRect, scale: Float): HudToolbarLayout =
        HudToolbarLayout.compute(screen.scaled(1f / scale), HOTBAR_CLEARANCE / scale, placements.map { it.rect.uiRect().scaled(1f / scale) })

    private fun inspectorLayout(
        screen: UiRect,
        toolbar: HudToolbarLayout,
        scale: Float,
        placement: HudManager.Placement?,
    ): HudInspectorLayout? {
        if (placement == null || dragging != null || popupOpen) return null
        return HudInspectorLayout.compute(
            screen, placement.rect.uiRect().scaled(1f / scale), toolbar.bar,
            placements.filterNot { it === placement }.map { it.rect.uiRect().scaled(1f / scale) },
            placement.widget.feature.toggleable,
        )
    }

    private fun onChrome(x: Float, y: Float, toolbar: HudToolbarLayout, inspector: HudInspectorLayout?) =
        toolbar.bar.contains(x, y) || inspector?.panel?.contains(x, y) == true

    private fun viewport() = HudSize(width.toFloat(), height.toFloat())
    private fun active() = placements.firstOrNull { it.widget.setting === selected }
    private fun at(x: Float, y: Float): HudManager.Placement? {
        return active()?.takeIf { it.rect.uiRect().contains(x, y) }
            ?: placements.lastOrNull { it.rect.uiRect().contains(x, y) }
    }
    private fun HudRect.uiRect() = UiRect(x, y, width, height)

    private companion object {
        var rememberedEnabledOnly = true
        var rememberedIslandFilter: SkyBlockIsland? = null
        const val ALL_ISLANDS = "all islands"
        const val ISLAND_POPUP_WIDTH = 180f
        const val saveFailure = "couldnt save hud changes"
        const val gridStep = 16f
        val shortcuts = listOf(
            UiHint("drag", "move"), UiHint("scroll", "scale"), UiHint("arrows", "nudge"),
            UiHint("shift+arrows", "nudge 5 px"), UiHint("shift+drag", "skip snap"),
            UiHint("right click", "on or off"), UiHint("double click", "settings"),
            UiHint("g", "toggle grid"), UiHint("f", "filter widgets"), UiHint("i", "filter islands"),
            UiHint("r", "reset widget"), UiHint("shift+r", "reset visible"),
            UiHint("ctrl+z", "undo"), UiHint("esc", "cancel or close"),
        )
        const val UNDO_LIMIT = 32
        const val GRID_COLOR = 0x2CAEC1DE
        const val HOTBAR_CLEARANCE = 44f
    }
}

internal fun hudEditorIslands(widgets: Collection<HudWidget>): List<SkyBlockIsland> =
    widgets.flatMap { it.feature.islands }.distinct().sortedBy { it.displayName }
