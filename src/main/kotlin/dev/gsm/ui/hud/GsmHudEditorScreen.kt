package dev.gsm.ui.hud

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.config.HudElementSetting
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
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import java.util.Locale
import kotlin.math.roundToInt

class GsmHudEditorScreen(parent: Screen? = null, focus: HudElementSetting? = null) : GsmSkijaScreen("HUD Editor", parent) {
    override fun uiScale() = minecraft.window.guiScale.toFloat()
    override val backgroundScrim get() = if (selected == null) RESTING_SCRIM else EDITING_SCRIM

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
    private var worldFilter: HudWorld? = when (val picked = rememberedWorldFilter) {
        null -> HudWorld.here(GsmMod.skyBlock.island.takeIf { GsmMod.skyBlock.inSkyBlock }, HudManager.registeredWidgets)
        else -> picked.world
    }
    private val worldsByLabel = HudWorld.available(HudManager.registeredWidgets).associateBy { it.label }
    private var worldDropdown: DropdownPopup? = null
    private var worldPopupBox: UiRect? = null
    private var widgetList: HudWidgetList? = null
    private var widgetListBox: UiRect? = null
    private var shortcutsOpen = false
    private var shortcutsBox: UiRect? = null
    private var shortcutsOffset = 0
    private var shortcutsCapacity = shortcuts.size
    private var dockOpacity = 1f
    private var gridVisible = false

    private val popupOpen get() = worldDropdown != null || widgetList != null || shortcutsOpen
    private var placements = emptyList<HudManager.Placement>()
    private val undo = ArrayDeque<Map<HudElementSetting, BoundsEdit>>()
    private var saveAt: Long? = null
    private var saveFailedUntil: Long? = null

    init {
        HudManager.registeredWidgets.firstOrNull { it.setting === focus }?.let { widget ->
            if (!widget.matchesEditorFilters(enabledOnly = false, worldFilter)) {
                worldFilter = HudWorld.containing(widget, HudManager.registeredWidgets)
            }
        }
    }

    override fun extractUnderUi(graphics: GuiGraphicsExtractor) {
        val style = HudManager.style()
        val viewport = viewport()
        val drag = dragging
        val measured = HudManager.placements(viewport, preview = true, style, enabledOnly, worldFilter, pinned = selected)
        if (drag != null) {
            val index = measured.indexOfFirst { drag.setting === it.widget.setting && drag.initial == it.bounds }
            if (index >= 0) {
                val placement = measured[index]
                measured[index] = placement.copy(rect = HudLayoutMath.clamp(placement.rect.copy(x = drag.start.x, y = drag.start.y), viewport))
            }
        }
        placements = HudManager.arrangePreview(measured, viewport, minecraft.window.guiScale, drag?.setting, HudManager.vanillaZones(viewport))
        HudManager.drawPlacements(graphics, placements, font, style, preview = true, selected = active())
    }

    override fun contentKey(): Any = placements.map { it.rect }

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
        if (dragging == null) {
            val restingFrame = if (selectedPlacement != null) DIMMED_FRAME else RESTING_FRAME
            placements.filter { it !== hovered && it !== selectedPlacement }
                .forEach { draw.border(it.rect.uiRect().inset(-3f), restingFrame, UiTheme.markRadius) }
        }
        if (hovered != null && hovered !== selectedPlacement) {
            drawWidgetFrame(draw, hovered.rect.uiRect(), selected = false)
        }
        if (selectedPlacement != null) {
            drawWidgetFrame(draw, selectedPlacement.rect.uiRect(), selected = true)
        }
        if (placements.isEmpty()) {
            val hiddenByFilter = enabledOnly && HudManager.registeredWidgets.any { it.matchesEditorFilters(enabledOnly = false, worldFilter) }
            val empty = if (hiddenByFilter) "no hud widgets on here, press w to turn some on" else "no hud widgets"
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
            if (hovered != null && hovered !== selectedPlacement && !popupOpen) {
                drawWidgetTag(chrome, chromeScreen, hovered.rect.uiRect().scaled(1f / chromeScale), hovered.widget.label)
            }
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
            if (popupOpen) drawPopup(chrome, chromeScreen, toolbar, seconds)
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
        draw.border(frame, if (selected) UiTheme.accent else UiTheme.secondary, UiTheme.markRadius)
    }

    private fun drawWidgetTag(draw: UiDraw, screen: UiRect, widget: UiRect, label: String) {
        val width = minOf(SkijaFonts.measureWidth(label, UiTheme.smallSize) + 14f, screen.w - 8f)
        val height = 18f
        val x = widget.x.coerceIn(screen.x + 4f, maxOf(screen.x + 4f, screen.right - width - 4f))
        val above = widget.y - height - 6f
        val y = if (above >= screen.y + 4f) above else minOf(widget.bottom + 6f, screen.bottom - height - 4f)
        val tag = UiRect(x, y, width, height)
        draw.panel(tag, UiTheme.popup, UiTheme.markRadius)
        draw.text(label, tag.x + 7f, tag.cy, UiTheme.text, UiTheme.smallSize, tag.w - 14f)
    }

    private fun drawToolbar(draw: UiDraw, toolbar: HudToolbarLayout) {
        draw.shadow(toolbar.bar)
        draw.panel(toolbar.bar, UiTheme.panel)
        for ((action, box) in toolbar.controls) {
            when (action) {
                HudDockAction.WORLD -> {
                    draw.face(box, active = worldDropdown != null)
                    if (box.w >= 18f) draw.chevron(box.right - 10f, box.cy, Direction.DOWN)
                    draw.text(worldFilterLabel(), box.x + 9f, box.cy, maxWidth = box.w - 27f)
                }
                HudDockAction.FILTER -> draw.button(box, if (enabledOnly) "Enabled" else "All HUDs", active = enabledOnly)
                HudDockAction.WIDGETS -> drawIconButton(draw, box, UiIcon.EYE, active = widgetList != null)
                HudDockAction.GRID -> drawIconButton(draw, box, UiIcon.GRID, active = gridVisible)
                HudDockAction.UNDO -> drawIconButton(draw, box, UiIcon.UNDO, enabled = undo.isNotEmpty())
                HudDockAction.RESET -> drawIconButton(draw, box, UiIcon.RESET)
                HudDockAction.HELP -> draw.button(box, "?", active = shortcutsOpen)
                HudDockAction.DONE -> draw.primaryButton(box, "Done")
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
        val enabled = placement.widget.shown
        val info = layout.info
        draw.text(placement.widget.label, info.x, info.cy - 8f, if (enabled) UiTheme.text else UiTheme.secondary,
            maxWidth = info.w, strong = true)
        draw.text(placementDetail(placement), info.x, info.cy + 8f, UiTheme.muted, UiTheme.smallSize, info.w, mono = true)
        for ((action, box) in layout.controls) {
            when (action) {
                HudInspectorAction.SMALLER -> draw.button(box, "−")
                HudInspectorAction.LARGER -> draw.button(box, "+")
                HudInspectorAction.RESET -> drawIconButton(draw, box, UiIcon.RESET,
                    enabled = placement.widget.setting.bounds != placement.widget.setting.defaultValue)
                HudInspectorAction.TOGGLE -> draw.button(box, if (enabled) "On" else "Off", active = enabled)
                HudInspectorAction.SETTINGS -> drawIconButton(draw, box, UiIcon.SETTINGS)
            }
        }
    }

    private fun drawControlTooltip(draw: UiDraw, screen: UiRect, toolbar: HudToolbarLayout, inspector: HudInspectorLayout?) {
        val dockAction = toolbar.actionAt(draw.mouseX, draw.mouseY)
        val widgetAction = inspector?.actionAt(draw.mouseX, draw.mouseY)
        val label = when (dockAction) {
            HudDockAction.WORLD -> worldFilterLabel().takeIf {
                SkijaFonts.measureWidth(it, UiTheme.bodySize) > toolbar[HudDockAction.WORLD].w - 27f
            }
            HudDockAction.FILTER -> if (enabledOnly) "Show All Widgets" else "Show Enabled Widgets"
            HudDockAction.WIDGETS -> "Widget List"
            HudDockAction.GRID -> "Toggle Grid"
            HudDockAction.UNDO -> "Undo"
            HudDockAction.RESET -> if (worldFilter == null) "Reset All Widgets" else "Reset Visible Widgets"
            HudDockAction.HELP -> "Shortcuts"
            HudDockAction.DONE, null -> when (widgetAction) {
                HudInspectorAction.SMALLER -> "Scale Down"
                HudInspectorAction.LARGER -> "Scale Up"
                HudInspectorAction.RESET -> "Reset Position"
                HudInspectorAction.TOGGLE -> "Toggle Widget"
                HudInspectorAction.SETTINGS -> "Settings"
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

    private fun drawPopup(draw: UiDraw, screen: UiRect, toolbar: HudToolbarLayout, seconds: Float) {
        val area = hudEditorPopupArea(screen, toolbar.bar)
        worldDropdown?.let { popup ->
            val anchor = hudEditorPopupAnchor(toolbar.bar, toolbar[HudDockAction.WORLD])
            worldPopupBox = popup.draw(draw, anchor, area, minWidth = WORLD_POPUP_WIDTH)
        }
        widgetList?.let { list ->
            val anchor = hudEditorPopupAnchor(toolbar.bar, toolbar[HudDockAction.WIDGETS])
            widgetListBox = list.draw(draw, anchor, area, selectedWidget(), seconds)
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

    private fun placementDetail(placement: HudManager.Placement): String {
        val scaleText = String.format(Locale.ROOT, "%.2f", placement.bounds.scale).trimEnd('0').trimEnd('.')
        return "${placement.rect.x.roundToInt()}, ${placement.rect.y.roundToInt()}  ${scaleText}x"
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (dragging != null) return true
        val previousWidget = lastClickedWidget
        lastClickedWidget = null
        val x = event.x().toFloat()
        val y = event.y().toFloat()
        worldDropdown?.let { popup ->
            val scale = chromeScale()
            val popupX = x / scale
            val popupY = y / scale
            if (worldPopupBox?.contains(popupX, popupY) != true) closeWorldDropdown()
            else if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                popup.optionAt(popupX, popupY)?.let(::chooseWorld)
            }
            return true
        }
        widgetList?.let { list ->
            val scale = chromeScale()
            val popupX = x / scale
            val popupY = y / scale
            if (widgetListBox?.contains(popupX, popupY) != true) closeWidgetList()
            else if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                list.hit(popupX, popupY)?.let(::useWidgetListHit)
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
            toggleWidget(hit.widget)
            return true
        }
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val action = toolbar.actionAt(chromeX, chromeY)
        val widgetAction = inspector?.actionAt(chromeX, chromeY)
        when {
            action != null -> activateDock(action)
            widgetAction != null && placement != null -> activateInspector(widgetAction, placement)
            onChrome(chromeX, chromeY, toolbar, inspector) -> Unit
            hit != null && doubleClick && previousWidget === hit.widget.setting -> openSettings(hit.widget)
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
            HudDockAction.WORLD -> openWorldDropdown()
            HudDockAction.FILTER -> setEnabledOnly(!enabledOnly)
            HudDockAction.WIDGETS -> openWidgetList()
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
            HudInspectorAction.RESET -> reset(listOf(placement.widget.setting))
            HudInspectorAction.TOGGLE -> toggleWidget(placement.widget)
            HudInspectorAction.SETTINGS -> openSettings(placement.widget)
        }
    }

    private fun openSettings(widget: HudWidget) {
        minecraft.gui.setScreen(GsmConfigScreen(this, widget.feature))
    }

    private fun toggleWidget(widget: HudWidget) {
        if (widget.offInSettings) return openSettings(widget)
        selected = widget.setting
        if (!widget.toggle()) return openSettings(widget)
        saveAt = nowMs()
        flushSave()
        if (enabledOnly && !widget.shown) setEnabledOnly(true)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val drag = dragging ?: return false
        val placement = active() ?: return false
        val x = event.x().toFloat() - drag.x
        val y = event.y().toFloat() - drag.y
        if (event.hasShiftDown() && x == drag.start.x && y == drag.start.y && drag.setting.bounds.scale == drag.initial.scale) {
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
        worldDropdown?.let { popup ->
            val scale = chromeScale()
            if (worldPopupBox?.contains(x.toFloat() / scale, y.toFloat() / scale) == true) popup.scroll(scrollY)
            return true
        }
        widgetList?.let { list ->
            val scale = chromeScale()
            if (widgetListBox?.contains(x.toFloat() / scale, y.toFloat() / scale) == true) list.scroll(scrollY)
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
        if (!scrollY.isFinite() || scrollY == 0.0) return false
        val drag = dragging
        if (drag != null) {
            val placement = active() ?: return false
            scaleWhileDragging(drag, placement, x.toFloat(), y.toFloat(), scrollY.toFloat() * .1f)
            return true
        }
        val screen = screenRect()
        val toolbar = toolbarLayout(screen, scale)
        val selectedPlacement = active()
        val inspector = inspectorLayout(screen.scaled(1f / scale), toolbar, scale, selectedPlacement)
        if (onChrome(chromeX, chromeY, toolbar, inspector)) return false
        val placement = at(x.toFloat(), y.toFloat()) ?: selectedPlacement ?: return false
        scaleWidget(placement, scrollY.toFloat() * .1f)
        return true
    }

    private fun scaleWhileDragging(drag: Drag, placement: HudManager.Placement, mouseX: Float, mouseY: Float, change: Float) {
        val bounds = drag.setting.bounds
        val nextScale = (bounds.scale + change).coerceIn(HudBounds.MIN_SCALE, HudBounds.MAX_SCALE)
        if (nextScale == bounds.scale) return
        val viewport = viewport()
        val layoutBounds = placement.layoutBounds(bounds, viewport)
        val shownScale = placement.layoutBounds(bounds.copy(scale = nextScale), viewport).scale
        val ratio = shownScale / layoutBounds.scale
        val contentWidth = maxOf(layoutBounds.width, placement.size.width)
        val contentHeight = maxOf(layoutBounds.height, placement.size.height)
        val rect = HudRect(mouseX - drag.x * ratio, mouseY - drag.y * ratio, contentWidth * shownScale, contentHeight * shownScale)
        val clamped = HudLayoutMath.clamp(rect, viewport)
        snap = null
        dragging = drag.copy(x = mouseX - clamped.x, y = mouseY - clamped.y)
        setBounds(drag.setting, HudLayoutMath.reanchor(clamped, HudSize(bounds.width, bounds.height), nextScale, viewport))
    }

    private fun scaleWidget(placement: HudManager.Placement, change: Float) {
        val entry = placement.widget.setting
        selected = entry
        val bounds = entry.bounds
        val scale = (bounds.scale + change).coerceIn(HudBounds.MIN_SCALE, HudBounds.MAX_SCALE)
        if (scale == bounds.scale) return
        val resolved = HudLayoutMath.resolve(placement.layoutBounds(bounds, viewport()), placement.size, viewport())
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
        worldDropdown?.let { popup ->
            when {
                event.isEscape -> closeWorldDropdown()
                event.isConfirmation -> chooseWorld(popup.focusedOption)
                event.key() == InputConstants.KEY_UP -> popup.move(-1)
                event.key() == InputConstants.KEY_DOWN -> popup.move(1)
            }
            return true
        }
        widgetList?.let { list ->
            when {
                event.isEscape -> if (list.hasQuery) list.clearQuery() else closeWidgetList()
                event.key() == InputConstants.KEY_W && !list.hasQuery -> closeWidgetList()
                event.key() == InputConstants.KEY_BACKSPACE -> list.backspace()
                event.isConfirmation -> list.focusedWidget?.let(::selectWidget)
                event.key() == InputConstants.KEY_SPACE && !list.hasQuery -> list.focusedWidget?.let(::toggleWidget)
                event.key() == InputConstants.KEY_UP -> list.move(-1)
                event.key() == InputConstants.KEY_DOWN -> list.move(1)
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
            openWorldDropdown()
            return true
        }
        if (event.key() == InputConstants.KEY_W) {
            openWidgetList()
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

    override fun charTyped(event: CharacterEvent): Boolean {
        val list = widgetList ?: return super.charTyped(event)
        if (!event.isAllowedChatCharacter) return true
        val text = event.codepointAsString()
        if (text == " " && !list.hasQuery) return true
        list.appendQuery(text)
        return true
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

    private fun worldFilterLabel() = worldFilter?.label ?: ALL_WORLDS

    private fun openWorldDropdown() {
        worldDropdown = DropdownPopup(listOf(ALL_WORLDS) + worldsByLabel.keys, ::worldFilterLabel)
    }

    private fun closeWorldDropdown() {
        worldDropdown = null
        worldPopupBox = null
    }

    private fun openWidgetList() {
        widgetList = HudWidgetList(HudManager.registeredWidgets.filter { it.matchesEditorFilters(enabledOnly = false, worldFilter) })
    }

    private fun closeWidgetList() {
        widgetList = null
        widgetListBox = null
    }

    private fun useWidgetListHit(hit: HudWidgetList.Hit) {
        when (hit.part) {
            HudWidgetList.Part.ROW -> selectWidget(hit.widget)
            HudWidgetList.Part.TOGGLE -> toggleWidget(hit.widget)
            HudWidgetList.Part.SETTINGS -> openSettings(hit.widget)
        }
    }

    private fun selectWidget(widget: HudWidget) {
        closeWidgetList()
        selected = widget.setting
    }

    private fun selectedWidget() = HudManager.registeredWidgets.firstOrNull { it.setting === selected }

    private fun chooseWorld(option: String) {
        closeWorldDropdown()
        worldFilter = worldsByLabel[option]
        rememberedWorldFilter = PickedWorld(worldFilter)
        applyFilters()
    }

    private fun applyFilters() {
        val widget = active()?.widget ?: HudManager.registeredWidgets.firstOrNull { it.setting === selected }
        if (widget != null && !widget.matchesEditorFilters(enabledOnly, worldFilter)) {
            finishDrag()
            clearSelection()
        }
        placements = placements.filter { it.widget.setting === selected || it.widget.matchesEditorFilters(enabledOnly, worldFilter) }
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
        if (worldFilter == null) HudManager.registeredWidgets.map { it.setting } else visibleSettings()

    private fun visibleSettings() = HudManager.registeredWidgets
        .filter { it.matchesEditorFilters(enabledOnly, worldFilter) }
        .map { it.setting }

    private fun undoBounds() {
        val allowed = if (worldFilter == null) null else editableSettings().toSet()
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
        if (placement.bounds == bounds) placement.rect else HudLayoutMath.resolve(placement.layoutBounds(bounds, viewport()), placement.size, viewport())

    private fun position(placement: HudManager.Placement, bounds: HudBounds, rect: HudRect): HudBounds {
        val moved = HudLayoutMath.move(placement.layoutBounds(bounds, viewport()), placement.size, viewport(), rect.x, rect.y)
        return bounds.copy(x = moved.x, y = moved.y)
    }

    override fun resize(width: Int, height: Int) {
        finishDrag()
        closeWorldDropdown()
        closeWidgetList()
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
            placement.widget.canToggle,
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

    private data class PickedWorld(val world: HudWorld?)

    private companion object {
        var rememberedEnabledOnly = true
        var rememberedWorldFilter: PickedWorld? = null
        const val ALL_WORLDS = "All Worlds"
        const val WORLD_POPUP_WIDTH = 180f
        const val saveFailure = "couldnt save hud changes"
        const val gridStep = 16f
        val shortcuts = listOf(
            UiHint("drag", "move"), UiHint("scroll", "scale"), UiHint("arrows", "nudge"),
            UiHint("shift+arrows", "nudge 5 px"), UiHint("shift+drag", "skip snap"),
            UiHint("right click", "on or off"), UiHint("double click", "settings"),
            UiHint("g", "toggle grid"), UiHint("f", "filter widgets"), UiHint("i", "filter worlds"),
            UiHint("w", "widget list"), UiHint("space", "on or off in list"),
            UiHint("r", "reset widget"), UiHint("shift+r", "reset visible"),
            UiHint("ctrl+z", "undo"), UiHint("esc", "cancel or close"),
        )
        const val UNDO_LIMIT = 32
        const val RESTING_SCRIM = 0xA6090A0C.toInt()
        const val EDITING_SCRIM = 0xC4090A0C.toInt()
        const val GRID_COLOR = 0x2CAEC1DE
        const val RESTING_FRAME = 0x30FFFFFF
        const val DIMMED_FRAME = 0x16FFFFFF
        const val HOTBAR_CLEARANCE = 44f
    }
}
