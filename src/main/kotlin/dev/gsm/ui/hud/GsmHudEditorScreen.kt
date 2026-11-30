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

class GsmHudEditorScreen(parent: Screen? = null, focus: HudElementSetting? = null) : GsmSkijaScreen("HUD Editor", parent) {
    override fun uiScale() = minecraft.window.guiScale.toFloat()

    private data class Drag(val x: Float, val y: Float)

    private var selected = focus
    private var dragging: Drag? = null
    private var snap: HudSnap? = null
    private var enabledOnly = rememberedEnabledOnly &&
        HudManager.registeredWidgets.firstOrNull { it.setting === focus }?.feature?.enabled != false
    private var gridVisible = false
    private var allPlacements = emptyList<HudManager.Placement>()
    private var placements = emptyList<HudManager.Placement>()
    private var toolbar = HudToolbarLayout.compute(UiRect(0f, 0f, 0f, 0f))
    private var saveAt: Long? = null
    private var saveFailedUntil: Long? = null

    override fun extractUnderUi(graphics: GuiGraphicsExtractor) {
        val style = HudManager.style()
        allPlacements = HudManager.placements(viewport(), preview = true, style)
        placements = if (enabledOnly) allPlacements.filter { it.widget.feature.enabled } else allPlacements
        val selectedPlacement = active()
        for (placement in drawOrder(selectedPlacement)) {
            placement.draw(graphics, font, style, dimmed = !placement.widget.feature.enabled)
        }
    }

    internal override fun draw(draw: UiDraw, seconds: Float) {
        draw(draw, seconds, UiRect(0f, 0f, width.toFloat(), height.toFloat()), menuScale() / minecraft.window.guiScale.coerceAtLeast(1))
    }

    internal fun draw(draw: UiDraw, seconds: Float, screen: UiRect, chromeScale: Float) {
        val chromeScreen = UiRect(0f, 0f, screen.w / chromeScale, screen.h / chromeScale)
        val barWidth = chromeScreen.w.coerceAtMost(560f)
        val barBottom = chromeScreen.h - (HOTBAR_CLEARANCE + HOTBAR_GAP) / chromeScale
        val bar = UiRect((chromeScreen.w - barWidth) / 2, (barBottom - 40).coerceAtLeast(0f), barWidth, 40f)
        val hintStrip = UiRect(0f, bar.y - 30, chromeScreen.w, 22f)
        val layout = HudToolbarLayout.compute(bar)
        val dragged = active()?.takeIf { dragging != null }?.rect?.uiRect()
        toolbar = layout.scaled(chromeScale)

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
        val hovered = at(draw.mouseX, draw.mouseY)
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
            val empty = if (enabledOnly && allPlacements.isNotEmpty()) "No enabled HUD widgets" else "No HUD widgets"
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
                chrome.centered("All", allSegment, if (enabledOnly) UiTheme.muted else UiTheme.text)
                chrome.centered("Enabled", enabledSegment, if (enabledOnly) UiTheme.text else UiTheme.muted)
            }
            layout.reset?.let { chrome.button(it, layout.resetLabel) }
            chrome.primaryButton(layout.done, "Done")
            layout.status?.let { drawStatus(chrome, it, selectedPlacement ?: hovered) }
            if (dragged == null) chrome.hints(hints, chromeScreen.cx, hintStrip.cy, chromeScreen.w - 16)
        } finally {
            draw.canvas.restore()
        }
    }

    private fun drawStatus(chrome: UiDraw, status: UiRect, shown: HudManager.Placement?) {
        val failed = saveFailedUntil?.let { nowMs() < it } == true
        when {
            failed -> chrome.text(saveFailure, status.x, status.cy, UiTheme.error, maxWidth = status.w)
            shown == null -> chrome.text("Pick a widget", status.x, status.cy, UiTheme.muted, maxWidth = status.w)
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
        val x = event.x().toFloat()
        val y = event.y().toFloat()
        val hit = at(x, y)
        if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT) {
            val feature = (hit ?: return false).widget.feature
            selected = hit.widget.setting
            if (feature.toggleable) {
                feature.enabled = !feature.enabled
                saveConfig()
                if (enabledOnly && !feature.enabled) clearSelection()
            }
            return true
        }
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        when {
            hit != null && doubleClick -> minecraft.gui.setScreen(GsmConfigScreen(this, hit.widget.feature))
            hit != null -> {
                selected = hit.widget.setting
                dragging = Drag(x - hit.rect.x, y - hit.rect.y)
            }
            toolbar.done.contains(x, y) -> onClose()
            toolbar.reset?.contains(x, y) == true -> {
                allPlacements.forEach { setBounds(it.widget.setting, it.widget.setting.defaultValue) }
                flushSave()
            }
            toolbar.filter?.let { toolbar.enabledSegment(it).contains(x, y) } == true -> {
                setEnabledOnly(true)
                if (active()?.widget?.feature?.enabled == false) clearSelection()
            }
            toolbar.filter?.contains(x, y) == true -> setEnabledOnly(false)
            !toolbar.bar.contains(x, y) -> clearSelection()
        }
        return true
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val drag = dragging ?: return false
        val placement = active() ?: return false
        val rect = placement.rect.copy(x = round(event.x().toFloat() - drag.x), y = round(event.y().toFloat() - drag.y))
        val viewport = viewport()
        snap = if (shiftDown()) null else HudLayoutMath.snap(
            rect, viewport, placements.filterNot { it === placement }.map { it.rect },
            grid = gridStep.takeIf { gridVisible },
        )
        val entry = placement.widget.setting
        val bounds = entry.bounds
        val size = HudSize(bounds.width, bounds.height)
        setBounds(entry, HudLayoutMath.reanchor(snap?.rect ?: rect, size, bounds.scale, viewport))
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT || dragging == null) return false
        dragging = null
        snap = null
        flushSave()
        return true
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        if (scrollY == 0.0 || dragging != null) return false
        val placement = at(x.toFloat(), y.toFloat())
            ?: active()?.takeUnless { toolbar.bar.contains(x.toFloat(), y.toFloat()) } ?: return false
        val entry = placement.widget.setting
        selected = entry
        val bounds = entry.bounds
        val scale = (bounds.scale + scrollY.toFloat() * .1f).coerceIn(.5f, 3f)
        setBounds(entry, bounds.copy(scale = scale))
        return true
    }

    override fun keyReleased(event: KeyEvent): Boolean {
        if (event.key() != InputConstants.KEY_G) return super.keyReleased(event)
        gridVisible = !gridVisible
        snap = null
        return true
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val placement = active()
        if (placement != null) {
            if (event.key() == InputConstants.KEY_R) return resetSelection()
            val offset = when (event.key()) {
                InputConstants.KEY_LEFT -> -1f to 0f
                InputConstants.KEY_RIGHT -> 1f to 0f
                InputConstants.KEY_UP -> 0f to -1f
                InputConstants.KEY_DOWN -> 0f to 1f
                else -> null
            }
            if (offset != null) {
                val entry = placement.widget.setting
                val viewport = viewport()
                val current = HudLayoutMath.resolve(entry.bounds, placement.size, viewport)
                setBounds(entry, HudLayoutMath.move(entry.bounds, placement.size, viewport,
                    current.x + offset.first, current.y + offset.second))
                return true
            }
        }
        return super.keyPressed(event)
    }

    override fun tick() {
        if (dragging == null && saveAt?.let { nowMs() >= it } == true) flushSave()
    }

    override fun onClose() {
        flushSave()
        super.onClose()
    }

    override fun removed() {
        dragging = null
        snap = null
        flushSave()
        if (saveFailedUntil?.let { nowMs() < it } == true) {
            minecraft.gui.hud.setOverlayMessage(Component.literal(saveFailure), false)
        }
        super.removed()
    }

    private fun setEnabledOnly(value: Boolean) {
        enabledOnly = value
        rememberedEnabledOnly = value
    }

    private fun clearSelection() {
        selected = null
        dragging = null
        snap = null
    }

    private fun resetSelection(): Boolean {
        val setting = selected ?: return false
        setBounds(setting, setting.defaultValue)
        snap = null
        dragging = null
        flushSave()
        return true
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

    private fun shiftDown(): Boolean =
        //? if >=26.3 {
        /*InputConstants.isKeyDown(InputConstants.KEY_LSHIFT) || InputConstants.isKeyDown(InputConstants.KEY_RSHIFT)
        *///?} else {
        InputConstants.isKeyDown(minecraft.window, InputConstants.KEY_LSHIFT) ||
            InputConstants.isKeyDown(minecraft.window, InputConstants.KEY_RSHIFT)
        //?}

    private fun viewport() = HudSize(width.toFloat(), height.toFloat())
    private fun active() = placements.firstOrNull { it.widget.setting === selected }
    private fun drawOrder(selectedPlacement: HudManager.Placement?) =
        placements.filterNot { it === selectedPlacement } + listOfNotNull(selectedPlacement)
    private fun at(x: Float, y: Float): HudManager.Placement? {
        if (toolbar.bar.contains(x, y)) return null
        return active()?.takeIf { it.rect.uiRect().contains(x, y) }
            ?: placements.lastOrNull { it.rect.uiRect().contains(x, y) }
    }
    private fun HudRect.uiRect() = UiRect(x, y, width, height)

    private companion object {
        var rememberedEnabledOnly = true
        const val saveFailure = "Could not save HUD changes"
        const val gridStep = 16f
        val hints = listOf(
            UiHint("Drag", "move"), UiHint("Scroll", "scale"), UiHint("Right-click", "on/off"),
            UiHint("Double-click", "settings"), UiHint("G", "grid"), UiHint("R", "reset"), UiHint("Shift", "no snap"),
        )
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
            val buttonY = bar.y + PADDING
            val buttonH = (bar.h - PADDING * 2).coerceAtLeast(0f)
            val doneWidth = tier.doneWidth.coerceAtMost((bar.w - PADDING * 2).coerceAtLeast(0f))
            val done = UiRect(bar.right - PADDING - doneWidth, buttonY, doneWidth, buttonH)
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
