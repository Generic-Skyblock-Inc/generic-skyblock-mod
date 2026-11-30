package dev.gsm.ui.hud

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.core.config.HudBounds
import dev.gsm.core.config.HudElementSetting
import dev.gsm.ui.screen.GsmConfigScreen
import dev.gsm.ui.screen.GsmSkijaScreen
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiHint
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.nowMs
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import java.util.Locale
import kotlin.math.round
import kotlin.math.roundToInt

class GsmHudEditorScreen(parent: Screen? = null, focus: HudElementSetting? = null) : GsmSkijaScreen("hud editor", parent) {
    override fun uiScale() = minecraft.window.guiScale.toFloat()

    private data class Drag(val setting: HudElementSetting, val initial: HudBounds, val start: HudRect, val x: Float, val y: Float)
    private data class BoundsEdit(val before: HudBounds, val after: HudBounds)

    private var selected = focus
    private var dragging: Drag? = null
    private var snap: HudSnap? = null
    private var enabledOnly = rememberedEnabledOnly &&
        HudManager.registeredWidgets.firstOrNull { it.setting === focus }?.feature?.enabled != false
    private var gridVisible = false
    private var placements = emptyList<HudManager.Placement>()
    private val undo = ArrayDeque<Map<HudElementSetting, BoundsEdit>>()
    private var saveAt: Long? = null
    private var saveFailedUntil: Long? = null

    override fun extractUnderUi(graphics: GuiGraphicsExtractor) {
        val style = HudManager.style()
        val viewport = viewport()
        val drag = dragging
        val measured = HudManager.placements(viewport, preview = true, style, enabledOnly).map { placement ->
            if (drag != null && drag.setting === placement.widget.setting && drag.initial == placement.bounds) {
                placement.copy(rect = HudLayoutMath.clamp(placement.rect.copy(x = drag.start.x, y = drag.start.y), viewport))
            } else placement
        }
        placements = HudManager.arrangePreview(measured, viewport, drag?.setting)
        val selectedPlacement = active()
        for (placement in drawOrder(selectedPlacement)) {
            placement.draw(graphics, font, style, dimmed = !placement.widget.feature.enabled)
        }
    }

    internal override fun draw(draw: UiDraw, seconds: Float) {
        draw(draw, seconds, screenRect(), chromeScale())
    }

    internal fun draw(draw: UiDraw, seconds: Float, screen: UiRect, chromeScale: Float) {
        val chromeScreen = UiRect(0f, 0f, screen.w / chromeScale, screen.h / chromeScale)
        val layout = toolbarLayout(screen, chromeScale)
        val bar = layout.bar
        val dragged = active()?.takeIf { dragging != null }?.rect?.uiRect()
        val toolbar = layout.scaled(chromeScale)

        if (gridVisible) {
            var x = gridStep
            while (x < screen.w) {
                draw.line(x, 0f, x, screen.h, gridColor, .5f)
                x += gridStep
            }
            var y = gridStep
            while (y < screen.h) {
                draw.line(0f, y, screen.w, y, gridColor, .5f)
                y += gridStep
            }
        }

        val selectedPlacement = active()
        val hovered = if (dragging == null) at(draw.mouseX, draw.mouseY, toolbar) else null
        for (placement in drawOrder(selectedPlacement)) {
            val rect = placement.rect.uiRect()
            when (placement) {
                selectedPlacement -> {
                    draw.border(rect.inset(-2f), UiTheme.accent, SELECTION_RADIUS)
                }
                hovered -> draw.border(rect.inset(-2f), UiTheme.edge, SELECTION_RADIUS)
            }
        }
        snap?.guideX?.let { draw.rule(it, 0f, screen.h, UiTheme.accent(GUIDE_ALPHA)) }
        snap?.guideY?.let { draw.divider(0f, screen.w, it, UiTheme.accent(GUIDE_ALPHA)) }
        if (placements.isEmpty()) {
            val empty = if (enabledOnly && HudManager.registeredWidgets.isNotEmpty()) "no enabled hud widgets" else "no hud widgets"
            draw.centered(empty, screen, UiTheme.secondary)
        }

        if (dragged?.intersects(toolbar.bar) == true) return
        draw.canvas.save()
        try {
            draw.canvas.scale(chromeScale, chromeScale)
            val chrome = draw.scaled(chromeScale)
            chrome.shadow(bar)
            chrome.panel(bar, UiTheme.panel)
            layout.filter?.let { filterButton ->
                val allSegment = layout.allSegment(filterButton)
                val enabledSegment = layout.enabledSegment(filterButton)
                chrome.fill(filterButton, UiTheme.input, UiTheme.controlRadius)
                chrome.fill((if (enabledOnly) enabledSegment else allSegment).inset(2f), UiTheme.pressed, UiTheme.markRadius)
                chrome.border(filterButton, UiTheme.outline)
                chrome.centered("all", allSegment, if (enabledOnly) UiTheme.muted else UiTheme.text)
                chrome.centered("enabled", enabledSegment, if (enabledOnly) UiTheme.text else UiTheme.muted)
            }
            layout.reset?.let { chrome.button(it, "reset all") }
            chrome.primaryButton(layout.done, "done")
            layout.status?.let { drawStatus(chrome, it, selectedPlacement ?: hovered) }
            if (dragged == null && bar.y >= 30f) chrome.hints(hints, chromeScreen.cx, bar.y - 19f, chromeScreen.w - 16)
        } finally {
            draw.canvas.restore()
        }
    }

    private fun drawStatus(chrome: UiDraw, status: UiRect, shown: HudManager.Placement?) {
        val failed = saveFailedUntil?.let { nowMs() < it } == true
        when {
            failed -> chrome.text(saveFailure, status.x, status.cy, UiTheme.error, maxWidth = status.w)
            shown == null -> chrome.text("pick a widget", status.x, status.cy, UiTheme.muted, maxWidth = status.w)
            else -> {
                val detail = placementDetail(shown)
                val nameText = placementName(shown)
                val split = HudToolbarLayout.splitStatus(
                    status.w,
                    SkijaFonts.measureWidth(nameText, UiTheme.bodySize, strong = true),
                    SkijaFonts.measureWidth(detail, UiTheme.smallSize, mono = true),
                )
                val name = SkijaFonts.truncate(nameText, split.nameMaxWidth, UiTheme.bodySize, strong = true)
                val nameColor = if (shown.widget.feature.enabled) UiTheme.text else UiTheme.secondary
                chrome.text(name, status.x, status.cy, nameColor, strong = true, maxWidth = split.nameMaxWidth)
                if (split.showDetail) {
                    val nameWidth = SkijaFonts.measureWidth(name, UiTheme.bodySize, strong = true)
                        .coerceAtMost(split.nameMaxWidth)
                    val detailX = status.x + nameWidth + HudToolbarLayout.STATUS_GAP
                    chrome.text(detail, detailX, status.cy + .5f, UiTheme.muted, UiTheme.smallSize, mono = true,
                        maxWidth = status.right - detailX)
                }
            }
        }
    }

    private fun placementName(placement: HudManager.Placement): String {
        val feature = placement.widget.feature
        return if (feature.settings.count { it is HudElementSetting } > 1) placement.widget.setting.name else feature.name
    }

    private fun placementDetail(placement: HudManager.Placement): String {
        val scaleText = String.format(Locale.ROOT, "%.1f", placement.scale)
        return "${placement.rect.x.roundToInt()}, ${placement.rect.y.roundToInt()}  ${scaleText}x"
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (dragging != null) return true
        val x = event.x().toFloat()
        val y = event.y().toFloat()
        val toolbar = inputToolbar()
        val hit = at(x, y, toolbar)
        if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            val feature = (hit ?: return false).widget.feature
            selected = hit.widget.setting
            if (feature.toggleable) {
                feature.enabled = !feature.enabled
                saveAt = nowMs()
                flushSave()
                if (enabledOnly && !feature.enabled) setEnabledOnly(true)
            }
            return true
        }
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        when {
            hit != null && doubleClick -> minecraft.gui.setScreen(GsmConfigScreen(this, hit.widget.feature))
            hit != null -> {
                val setting = hit.widget.setting
                selected = setting
                dragging = Drag(setting, setting.bounds, hit.rect, x - hit.rect.x, y - hit.rect.y)
            }
            toolbar.done.contains(x, y) -> onClose()
            toolbar.reset?.contains(x, y) == true -> reset(HudManager.registeredWidgets.map { it.setting })
            toolbar.filter?.let { toolbar.enabledSegment(it).contains(x, y) } == true -> setEnabledOnly(true)
            toolbar.filter?.contains(x, y) == true -> setEnabledOnly(false)
            !toolbar.bar.contains(x, y) -> clearSelection()
        }
        return true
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
        if (scrollY == 0.0 || dragging != null) return false
        val toolbar = inputToolbar()
        val placement = at(x.toFloat(), y.toFloat(), toolbar)
            ?: active()?.takeUnless { toolbar.bar.contains(x.toFloat(), y.toFloat()) } ?: return false
        val entry = placement.widget.setting
        selected = entry
        val bounds = entry.bounds
        val scale = (bounds.scale + scrollY.toFloat() * .1f).coerceIn(.5f, 3f)
        if (scale != bounds.scale) {
            val resolved = HudLayoutMath.resolve(placement.layoutBounds(bounds), placement.size, viewport())
            val shown = currentRect(placement, bounds)
            val current = if (resolved == shown) bounds else position(placement, bounds, shown)
            editBounds(entry, current.copy(scale = scale))
        }
        return true
    }

    override fun keyReleased(event: KeyEvent): Boolean {
        if (event.key() != InputConstants.KEY_G) return super.keyReleased(event)
        gridVisible = !gridVisible
        snap = null
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (dragging != null) return if (event.isEscape) {
            val drag = checkNotNull(dragging)
            setBounds(drag.setting, drag.initial)
            finishDrag()
            true
        } else false
        if (event.hasControlDownWithQuirk() && event.key() == InputConstants.KEY_Z) {
            while (undo.isNotEmpty()) {
                val edits = undo.removeLast()
                if (edits.all { (setting, edit) -> setting.bounds == edit.after }) {
                    edits.forEach { (setting, edit) -> setBounds(setting, edit.before) }
                    break
                }
            }
            return true
        }
        if (event.key() == InputConstants.KEY_F) {
            setEnabledOnly(!enabledOnly)
            return true
        }
        if (event.key() == InputConstants.KEY_R && event.hasShiftDown()) {
            reset(HudManager.registeredWidgets.map { it.setting })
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
                val moved = HudLayoutMath.clamp(current.copy(x = current.x + offset.first, y = current.y + offset.second), viewport())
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
        if (value) {
            if (active()?.widget?.feature?.enabled == false) clearSelection()
            placements = placements.filter { it.widget.feature.enabled }
        }
    }

    private fun clearSelection() {
        selected = null
        dragging = null
        snap = null
    }

    private fun finishDrag() {
        val drag = dragging ?: return
        if (drag.initial != drag.setting.bounds) remember(mapOf(drag.setting to drag.initial))
        snap = null
        dragging = null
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
        placements = emptyList()
        super.resize(width, height)
    }

    private fun chromeScale() = menuScale() / minecraft.window.guiScale.coerceAtLeast(1)
    private fun screenRect() = UiRect(0f, 0f, width.toFloat(), height.toFloat())
    private fun inputToolbar(): HudToolbarLayout {
        val scale = chromeScale()
        return toolbarLayout(screenRect(), scale).scaled(scale)
    }

    internal fun toolbarLayout(screen: UiRect, scale: Float): HudToolbarLayout {
        val width = screen.w / scale
        val height = screen.h / scale
        val barWidth = width.coerceAtMost(560f)
        val barHeight = height.coerceAtMost(40f)
        val bottom = (height - (HOTBAR_CLEARANCE + HOTBAR_GAP) / scale).coerceIn(barHeight, height)
        return HudToolbarLayout.compute(UiRect((width - barWidth) / 2, bottom - barHeight, barWidth, barHeight))
    }

    private fun viewport() = HudSize(width.toFloat(), height.toFloat())
    private fun active() = placements.firstOrNull { it.widget.setting === selected }
    private fun drawOrder(selectedPlacement: HudManager.Placement?) =
        placements.filterNot { it === selectedPlacement } + listOfNotNull(selectedPlacement)
    private fun at(x: Float, y: Float, toolbar: HudToolbarLayout): HudManager.Placement? {
        if (toolbar.bar.contains(x, y)) return null
        return active()?.takeIf { it.rect.uiRect().contains(x, y) }
            ?: placements.lastOrNull { it.rect.uiRect().contains(x, y) }
    }
    private fun HudRect.uiRect() = UiRect(x, y, width, height)

    private companion object {
        var rememberedEnabledOnly = true
        const val saveFailure = "couldnt save hud changes"
        const val gridStep = 16f
        val hints = listOf(
            UiHint("drag", "move"), UiHint("scroll", "scale"), UiHint("right click", "on/off"),
            UiHint("double click", "settings"), UiHint("g", "grid"), UiHint("f", "filter"), UiHint("r", "reset"),
            UiHint("shift+r", "reset all"), UiHint("ctrl+z", "undo"), UiHint("shift", "no snap"),
        )
        const val UNDO_LIMIT = 32
        val gridColor = 0x30666670
        const val GUIDE_ALPHA = 0xB0
        const val SELECTION_RADIUS = 4f
        const val HOTBAR_CLEARANCE = 40f
        const val HOTBAR_GAP = 4f
    }
}

internal data class HudToolbarLayout(
    val bar: UiRect,
    val filter: UiRect?,
    val reset: UiRect?,
    val done: UiRect,
    val status: UiRect?,
    val resetLabel: String,
) {
    data class StatusSplit(val nameMaxWidth: Float, val showDetail: Boolean)

    private data class Tier(val filterWidth: Float?, val resetWidth: Float?, val doneWidth: Float, val resetLabel: String)

    val buttons get() = listOfNotNull(filter, reset, done)

    fun allSegment(filter: UiRect) = filter.copy(w = filter.w * FILTER_ALL_FRACTION)
    fun enabledSegment(filter: UiRect) = allSegment(filter).let { filter.copy(x = it.right, w = filter.w - it.w) }

    fun scaled(factor: Float) = HudToolbarLayout(
        bar.scaled(factor), filter?.scaled(factor), reset?.scaled(factor), done.scaled(factor),
        status?.scaled(factor), resetLabel,
    )

    companion object {
        const val PADDING = 7f
        const val BUTTON_GAP = 6f
        const val STATUS_INSET = 12f
        const val STATUS_GAP = 10f
        const val MIN_STATUS_WIDTH = 60f
        const val MIN_NAME_WIDTH = 40f
        const val FILTER_ALL_FRACTION = .36f

        private val tiers = listOf(
            Tier(104f, 76f, 60f, "Reset all"),
            Tier(100f, 52f, 48f, "Reset"),
            Tier(104f, null, 48f, "Reset"),
            Tier(null, null, 48f, "Reset"),
        )

        fun compute(bar: UiRect): HudToolbarLayout {
            val fitting = tiers.filter { buttonsWidth(it) <= bar.w }
            val tier = fitting.firstOrNull { statusWidth(bar.w, it) >= MIN_STATUS_WIDTH }
                ?: fitting.firstOrNull() ?: tiers.last()
            val padX = minOf(PADDING, bar.w / 2)
            val padY = minOf(PADDING, bar.h / 2)
            val buttonY = bar.y + padY
            val buttonH = bar.h - padY * 2
            val doneWidth = tier.doneWidth.coerceAtMost(bar.w - padX * 2)
            val done = UiRect(bar.right - padX - doneWidth, buttonY, doneWidth, buttonH)
            val reset = tier.resetWidth?.let { UiRect(done.x - BUTTON_GAP - it, buttonY, it, buttonH) }
            val filter = tier.filterWidth?.let { UiRect((reset ?: done).x - BUTTON_GAP - it, buttonY, it, buttonH) }
            val leftmost = filter ?: reset ?: done
            val statusX = bar.x + STATUS_INSET
            val statusWidth = leftmost.x - STATUS_INSET - statusX
            val status = if (statusWidth >= MIN_STATUS_WIDTH) UiRect(statusX, bar.y, statusWidth, bar.h) else null
            return HudToolbarLayout(bar, filter, reset, done, status, tier.resetLabel)
        }

        fun splitStatus(statusWidth: Float, nameWidth: Float, detailWidth: Float): StatusSplit {
            val nameRoom = statusWidth - detailWidth - STATUS_GAP
            val showDetail = nameRoom >= minOf(nameWidth, MIN_NAME_WIDTH)
            return StatusSplit(if (showDetail) nameRoom else statusWidth.coerceAtLeast(0f), showDetail)
        }

        private fun statusWidth(barWidth: Float, tier: Tier): Float =
            barWidth - buttonsWidth(tier) + PADDING - STATUS_INSET * 2

        private fun buttonsWidth(tier: Tier): Float =
            PADDING * 2 + listOfNotNull(tier.filterWidth, tier.resetWidth, tier.doneWidth)
                .let { it.sum() + BUTTON_GAP * (it.size - 1) }
    }
}
