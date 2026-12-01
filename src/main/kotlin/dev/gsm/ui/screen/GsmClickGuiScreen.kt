package dev.gsm.ui.screen

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.SettingEntry
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.features.general.GsmSettings
import dev.gsm.ui.UiSearchFilter
import dev.gsm.ui.hud.GsmHudEditorScreen
import dev.gsm.ui.skija.Direction
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiHint
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTextInput
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.icon
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import org.slf4j.LoggerFactory
import java.io.IOException
import kotlin.math.floor

class GsmClickGuiScreen internal constructor(
    parent: Screen?,
    initialPositions: Map<Category, ClickGuiPanelPosition>?,
    focus: Feature? = null,
    focusQuery: String = "",
) : GsmSkijaScreen("clickgui", parent) {
    @JvmOverloads
    constructor(parent: Screen? = null) : this(parent, null)

    private data class Panel(
        val category: Category,
        val whole: UiRect,
        val header: UiRect,
        val body: UiRect,
        val rows: List<Pair<Feature, UiRect>>,
    )
    private data class PanelDrag(val category: Category, val offsetX: Float, val offsetY: Float, val original: ClickGuiPanelPosition?)
    private data class SearchResults(val query: String, val featureCount: Int, val candidates: List<UiSearchFilter.Candidate>)
    private data class ModalSettings(val feature: Feature, val terms: List<String>, val featureCount: Int, val settings: List<SettingEntry>)

    private val store = ClickGuiLayoutStore {
        GsmPaths.default.let { it.resolveFile(it.uiLayoutFile) }
    }
    private val positions by lazy { (initialPositions ?: store.load()).toMutableMap() }
    private val zOrder = mutableListOf<Category>()
    private val scrolls = mutableMapOf<Category, UiScroll>()
    private val panelScroll = UiScroll()
    private val search = UiTextInput()
    private val featurePane = FeaturePane(::applyUiMode) { minecraft.gui.setScreen(GsmHudEditorScreen(this, it)) }
    private var dragging: PanelDrag? = null
    private var scrollbar: UiScroll? = null
    private var panels = emptyList<Panel>()
    private var features = emptyList<Feature>()
    private var searchResults: SearchResults? = null
    private var showing: Feature? = focus
    private var modalTerms = UiSearchFilter.terms(focusQuery)
    private var modalSettings: ModalSettings? = null
    private var footer = UiRect(0f, 0f, 0f, 0f)
    private var panelViewport = footer
    private var layoutSaveError: String? = null
    private var searchBox = footer
    private var settingsButton = footer
    private var hudButton = footer
    private var modal = footer
    private var modalClose = footer
    private val searching get() = search.value.isNotBlank()
    override val settingDragActive get() = featurePane.dragging

    internal override fun draw(draw: UiDraw, seconds: Float) {
        draw(draw, seconds, UiRect(0f, 0f, uiWidth, uiHeight), GsmMod.features.features, toUi(HOTBAR_CLEARANCE), GsmMod.config.lastSaveError)
    }

    internal fun draw(draw: UiDraw, seconds: Float, screen: UiRect, all: List<Feature>, hotbarClearance: Float, saveError: String?) {
        features = all
        val barWidth = minOf(420f, screen.w - 18).coerceAtLeast(1f)
        val clearance = minOf(hotbarClearance, (screen.h - 160).coerceAtLeast(0f))
        footer = UiRect((screen.w - barWidth) / 2, (screen.bottom - clearance - 48).coerceAtLeast(0f), barWidth, 42f)

        val categories = Category.entries.filter { category -> all.any { it.category == category } }
        for (category in categories) if (category !in zOrder) zOrder += category

        val matches = visibleSearchResults().groupBy(Feature::category)
        val defaultCategories = categories.filter { it in matches && positions[it]?.positioned != true }
        val columns = floor((screen.w - 24) / 168).toInt().coerceIn(1, maxOf(1, matches.size))
        val panelWidth = ((screen.w - 24 - (columns - 1) * 8) / columns).coerceIn(1f, 176f)
        val defaultStart = (screen.w - (columns * panelWidth + (columns - 1) * 8)) / 2
        val top = minOf(14f, footer.y / 4)
        val bottom = panelViewportBottom(top, footer.y)
        panelViewport = UiRect(0f, top, screen.w, bottom - top)
        val defaults = buildMap {
            for (column in 0 until columns) {
                val stack = defaultCategories.filterIndexed { index, _ -> index % columns == column }
                if (stack.isEmpty()) continue
                val x = defaultStart + column * (panelWidth + 8)
                val desiredBodies = stack.map { category -> bodyHeight(matches.getValue(category), positions[category]) }
                val bounds = scrollablePanelBounds(x, top, panelWidth, panelViewport.h, desiredBodies)
                stack.forEachIndexed { index, category -> put(category, bounds[index]) }
            }
        }
        val contentHeight = defaults.values.maxOfOrNull { (header, body) -> header.bottom + body - top } ?: 0f
        val panelOffset = panelScroll.layout(panelViewport, contentHeight, seconds)
        draw.withHoverSuppressed(showing != null) {
            drawPanels(draw, matches, defaults, panelWidth, panelOffset, screen.w, seconds)
            drawFooter(draw, screen, saveError)
            val panel = panels.lastOrNull { draw.hovered(it.whole) }
            if (panel != null && draw.hovered(panelViewport) && draw.hovered(panel.body)) {
                val description = panel.rows.firstOrNull { draw.hovered(it.second) }?.first?.description.orEmpty()
                if (description.isNotBlank()) draw.tooltip(description.lowercase().trimEnd('.'), screen)
            }
        }

        showing?.let { drawModal(draw, it, screen, seconds) }
        listOfNotNull(saveError, layoutSaveError).forEachIndexed { index, message ->
            val area = if (showing == null) footer else modal
            draw.centered(message.lowercase().trimEnd('.'), UiRect(area.x, area.y - 13 - index * 12, area.w, 12f), UiTheme.error, UiTheme.smallSize)
        }
        if (showing != null) featurePane.overlay(draw)
    }

    private fun visibleSearchResults(): Sequence<Feature> {
        val query = search.value
        val cached = searchResults
        val results = if (cached != null && cached.query == query && cached.featureCount == features.size) {
            cached
        } else {
            SearchResults(query, features.size, UiSearchFilter.candidates(features, UiSearchFilter.terms(query))).also { searchResults = it }
        }
        return results.candidates.asSequence().filter { it.visible }.map { it.feature }
    }

    private fun drawPanels(
        draw: UiDraw, matches: Map<Category, List<Feature>>, defaults: Map<Category, Pair<UiRect, Float>>,
        panelWidth: Float, panelOffset: Float, screenWidth: Float, seconds: Float,
    ) {
        draw.clipped(panelViewport) {
            val placements = zOrder.mapNotNull { category ->
                val features = matches[category] ?: return@mapNotNull null
                val position = positions[category]
                val collapsed = isCollapsed(position)
                val (header, bodyHeight) = defaults[category]?.let { (header, body) ->
                    header.copy(y = header.y - panelOffset) to body
                } ?: run {
                    val saved = checkNotNull(position)
                    val x = clampPanelX(saved.x, panelWidth, screenWidth)
                    val header = UiRect(x, positionedPanelY(saved.y, collapsed), panelWidth, PANEL_HEADER_HEIGHT)
                    val desired = bodyHeight(features, saved)
                    header to minOf(desired, (panelViewport.bottom - header.bottom).coerceAtLeast(minPanelBody(desired)))
                }
                val whole = header.copy(h = header.h + bodyHeight)
                if (!panelViewport.intersects(whole)) return@mapNotNull null
                Panel(category, whole, header, UiRect(header.x, header.bottom, header.w, bodyHeight), emptyList())
            }
            val hovered = placements.lastOrNull { draw.hovered(it.whole) }
            panels = placements.map { panel ->
                draw.withHoverSuppressed(panel !== hovered) {
                    drawPanel(draw, panel, matches.getValue(panel.category), isCollapsed(positions[panel.category]), seconds)
                }
            }
        }
        panelScroll.draw(draw)
    }

    private fun drawFooter(draw: UiDraw, screen: UiRect, saveError: String?) {
        if (panels.isEmpty()) {
            val message = if (searching) "no matches" else "no features"
            draw.centered(message, UiRect(0f, footer.y - 60, screen.w, 20f), UiTheme.secondary)
        } else if (showing == null && saveError == null && layoutSaveError == null) {
            draw.hints(HINTS, screen.cx, footer.y - HINT_CENTER_OFFSET, screen.w - 16)
        }
        draw.shadow(footer)
        draw.panel(footer, UiTheme.panel)
        val buttonHeight = footer.h - 14
        val hudWidth = minOf(88f, (footer.w - 92) / 2).coerceAtLeast(0f)
        searchBox = UiRect(footer.x + 7, footer.y + 7, (footer.w - hudWidth - buttonHeight - 26).coerceAtLeast(0f), buttonHeight)
        hudButton = UiRect(searchBox.right + 6, searchBox.y, hudWidth, buttonHeight)
        settingsButton = UiRect(hudButton.right + 6, searchBox.y, buttonHeight, buttonHeight)
        search.draw(draw, searchBox, "search", icon = true)
        draw.button(hudButton, "hud editor")
        draw.face(settingsButton, active = showing === GsmSettings)
        draw.icon(UiIcon.SETTINGS, settingsButton.cx, settingsButton.cy, if (draw.hovered(settingsButton)) UiTheme.text else UiTheme.secondary)
    }

    private fun bodyHeight(features: List<Feature>, position: ClickGuiPanelPosition?): Float =
        if (isCollapsed(position)) 0f else panelContentHeight(features.size)

    private fun isCollapsed(position: ClickGuiPanelPosition?) = !searching && position?.collapsed == true

    private fun positionedPanelY(y: Float, collapsed: Boolean): Float {
        val minY = maxOf(6f, panelViewport.y)
        val minBody = if (collapsed) 0f else MIN_PANEL_BODY
        return y.coerceIn(minY, (panelViewport.bottom - PANEL_HEADER_HEIGHT - minBody).coerceAtLeast(minY))
    }

    private fun drawPanel(
        draw: UiDraw, panel: Panel, features: List<Feature>, collapsed: Boolean, seconds: Float,
    ): Panel {
        val (category, whole, header, body) = panel
        val x = header.x
        draw.shadow(whole)
        draw.outlined(whole, UiTheme.panel, UiTheme.outline, UiTheme.panelRadius)
        draw.clipped(whole.inset(draw.hairline), UiTheme.panelRadius - draw.hairline) { draw.fill(header, UiTheme.raised) }
        draw.border(whole, UiTheme.outline, UiTheme.panelRadius)
        val overHeader = draw.hovered(header)
        draw.icon(category.icon, header.x + 17, header.cy, if (overHeader) UiTheme.text else UiTheme.secondary)
        draw.text(category.uiName.lowercase(), header.x + 33, header.cy, maxWidth = header.w - 56, strong = true)
        draw.chevron(header.right - 14, header.cy, if (collapsed) Direction.DOWN else Direction.UP,
            if (overHeader) UiTheme.secondary else UiTheme.muted)
        if (collapsed || body.h <= 0f) return panel

        draw.divider(x, body.right, body.y)
        val scroll = scrolls.getOrPut(category, ::UiScroll)
        val contentHeight = panelContentHeight(features.size)
        val offset = scroll.layout(body, contentHeight, seconds, trackInset = PANEL_SCROLL_TRACK_INSET)
        val scrollable = contentHeight > body.h
        val rows = features.mapIndexed { index, feature -> feature to panelRowRect(body, index, offset, scrollable) }
        draw.clipped(body) {
            for ((feature, row) in rows) {
                if (!body.intersects(row)) continue
                val active = feature.toggleable && feature.enabled
                draw.rowHover(row)
                if (active) draw.circle(row.x + 11, row.cy, 3.5f, UiTheme.accent)
                else if (feature.toggleable) draw.circle(row.x + 11, row.cy, 3.5f, UiTheme.outline)
                val color = if (active || !feature.toggleable) UiTheme.text else UiTheme.secondary
                val settings = settingsAffordance(feature, row)
                val textRight = settings?.x ?: row.right
                draw.text(feature.name.lowercase(), row.x + 22, row.cy, color, maxWidth = textRight - row.x - 28)
                if (settings != null) {
                    draw.icon(UiIcon.SETTINGS, settings.cx, settings.cy, if (draw.hovered(settings)) UiTheme.text else UiTheme.muted, 12f)
                }
            }
        }
        scroll.draw(draw)
        return panel.copy(rows = rows)
    }

    private fun drawModal(draw: UiDraw, feature: Feature, screen: UiRect, seconds: Float) {
        val modalWidth = minOf(580f, maxOf(screen.w * .63f, minOf(272f, screen.w - 16)))
        val modalHeight = minOf(480f, screen.h * .78f)
        modal = UiRect((screen.w - modalWidth) / 2, (screen.h - modalHeight) / 2, modalWidth, modalHeight)
        modalClose = UiRect(modal.right - FeaturePane.PADDING - 22, modal.y + (MODAL_HEADER - 28) / 2, 28f, 28f)
        draw.fill(screen, UiTheme.scrim)
        draw.shadow(modal, UiTheme.frameRadius)
        draw.outlined(modal, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        val titleX = modal.x + FeaturePane.PADDING
        draw.withHoverSuppressed(featurePane.hasActivePopup) {
            val icon = if (feature === GsmSettings) UiIcon.SETTINGS else feature.category.icon
            draw.icon(icon, titleX + 8, modal.y + MODAL_HEADER / 2, UiTheme.secondary)
            draw.title(feature.name.lowercase(), titleX + 24, modal.y + MODAL_HEADER / 2, modalClose.x - titleX - 32, UiTheme.modalTitleSize)
            draw.close(modalClose)
        }
        val pane = UiRect(modal.x, modal.y + MODAL_HEADER, modal.w, (modal.h - MODAL_HEADER).coerceAtLeast(0f))
        val cached = modalSettings
        val settings = if (cached != null && cached.feature === feature && cached.terms == modalTerms && cached.featureCount == features.size) {
            cached.settings
        } else {
            UiSearchFilter.settings(feature, modalTerms).also {
                modalSettings = ModalSettings(feature, modalTerms, features.size, it)
            }
        }
        featurePane.draw(draw, feature, settings, pane, screen, seconds, drawOverlay = false)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean =
        click(toUi(event.x()), toUi(event.y()), event.button())

    internal fun click(x: Float, y: Float, button: Int): Boolean {
        if (showing != null) {
            if (modal.w == 0f) return true
            if (featurePane.clickPopup(x, y, button)) return true
            if (!modal.contains(x, y) || (button == InputConstants.MOUSE_BUTTON_LEFT && modalClose.contains(x, y))) closeModal()
            else if (button == InputConstants.MOUSE_BUTTON_LEFT) featurePane.click(x, y)
            return true
        }
        if (footer.contains(x, y)) {
            if (button == InputConstants.MOUSE_BUTTON_LEFT) {
                if (searchBox.contains(x, y)) {
                    search.focus(x, UiTextInput.content(searchBox, icon = true))
                } else {
                    search.active = false
                    when {
                        hudButton.contains(x, y) -> minecraft.gui.setScreen(GsmHudEditorScreen(this))
                        settingsButton.contains(x, y) -> openFeature(GsmSettings)
                    }
                }
            }
            return true
        }
        search.active = false
        if (!panelViewport.contains(x, y)) return false
        if (button == InputConstants.MOUSE_BUTTON_LEFT && panelScroll.click(x, y)) {
            scrollbar = panelScroll
            return true
        }
        val panel = panels.lastOrNull { it.whole.contains(x, y) } ?: return false
        if (panel.header.contains(x, y)) {
            zOrder.remove(panel.category)
            zOrder += panel.category
            when (button) {
                InputConstants.MOUSE_BUTTON_LEFT -> dragging =
                    PanelDrag(panel.category, x - panel.header.x, y - panel.header.y, positions[panel.category])
                InputConstants.MOUSE_BUTTON_RIGHT -> {
                    val previous = positions[panel.category]
                    if (previous == null) positions[panel.category] = ClickGuiPanelPosition(0f, 0f, collapsed = true, positioned = false)
                    else if (previous.collapsed && !previous.positioned) positions.remove(panel.category)
                    else positions[panel.category] = previous.copy(collapsed = !previous.collapsed)
                    saveLayout()
                }
            }
            return true
        }
        val scroll = scrolls[panel.category]
        if (button == InputConstants.MOUSE_BUTTON_LEFT && scroll?.click(x, y) == true) {
            scrollbar = scroll
            return true
        }
        val hit = panel.rows.firstOrNull { it.second.contains(x, y) && panel.body.contains(x, y) }
        if (hit != null) {
            val (feature, row) = hit
            when {
                button == InputConstants.MOUSE_BUTTON_LEFT && settingsAffordance(feature, row)?.contains(x, y) == true ->
                    openFeature(feature, search.value)
                button == InputConstants.MOUSE_BUTTON_LEFT && feature.toggleable -> {
                    feature.enabled = !feature.enabled
                    saveConfig()
                }
                button == InputConstants.MOUSE_BUTTON_RIGHT || button == InputConstants.MOUSE_BUTTON_LEFT -> openFeature(feature, search.value)
            }
        }
        return true
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val x = toUi(event.x())
        val y = toUi(event.y())
        if (showing != null) {
            featurePane.drag(x, y)
            return true
        }
        if (scrollbar?.drag(y) == true) return true
        val drag = dragging ?: return false
        val header = panels.firstOrNull { it.category == drag.category }?.header ?: return false
        val collapsed = positions[drag.category]?.collapsed == true
        positions[drag.category] = ClickGuiPanelPosition(
            x = clampPanelX(x - drag.offsetX, header.w, uiWidth),
            y = positionedPanelY(y - drag.offsetY, isCollapsed(positions[drag.category])),
            collapsed = collapsed,
        )
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        if (showing != null) {
            featurePane.release()
            return true
        }
        if (scrollbar != null) {
            scrollbar?.release()
            scrollbar = null
            return true
        }
        return endDrag()
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val px = toUi(x)
        val py = toUi(y)
        if (showing != null) {
            featurePane.wheel(px, py, scrollY)
            return true
        }
        if (!panelViewport.contains(px, py)) return false
        val panel = panels.lastOrNull { it.whole.contains(px, py) }
        if (panel != null && panel.body.contains(px, py) && scrolls[panel.category]?.wheel(px, py, scrollY) == true) return true
        return panelScroll.wheel(px, py, scrollY)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (showing != null) {
            if (featurePane.key(event)) return true
            if (event.isEscape) closeModal()
            return true
        }
        if (event.isConfirmation && searching) {
            val result = visibleSearchResults().minByOrNull { it.category.ordinal }
            if (result != null) {
                openFeature(result, search.value)
                return true
            }
        }
        if (search.active) {
            if (event.isEscape || event.isConfirmation || event.key() == InputConstants.KEY_TAB) {
                search.active = false
                return true
            }
            val prior = search.value
            if (search.key(event)) {
                if (search.value != prior) resetScrolls()
                return true
            }
        }
        return super.keyPressed(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (showing != null) {
            featurePane.type(event)
            return true
        }
        if (!search.type(event)) return false
        resetScrolls()
        return true
    }

    override fun removed() {
        search.active = false
        featurePane.finish()
        scrollbar?.release()
        scrollbar = null
        endDrag()
        saveConfig()
        super.removed()
    }

    private fun closeModal() {
        featurePane.finish()
        showing = null
        modalTerms = emptyList()
    }

    private fun openFeature(feature: Feature, query: String = "") {
        search.active = false
        scrollbar?.release()
        scrollbar = null
        endDrag()
        featurePane.resetScroll()
        modal = UiRect(0f, 0f, 0f, 0f)
        modalTerms = UiSearchFilter.terms(query)
        showing = feature
    }

    private fun resetScrolls() {
        panels = emptyList()
        panelScroll.reset()
        scrolls.values.forEach(UiScroll::reset)
    }

    private fun endDrag(): Boolean {
        val drag = dragging ?: return false
        dragging = null
        if (positions[drag.category] != drag.original) saveLayout()
        return true
    }

    private fun saveLayout() {
        try {
            store.save(positions)
            layoutSaveError = null
        } catch (error: Exception) {
            if (error !is IOException && error !is SecurityException) throw error
            layoutSaveError = "could not save clickgui layout"
            logger.warn("Could not save GSM ClickGUI layout", error)
        }
    }

    private companion object {
        const val HOTBAR_CLEARANCE = 40.0
        const val MODAL_HEADER = 52f
        val HINTS = listOf(
            UiHint("click", "toggle"), UiHint("right-click", "settings"),
            UiHint("drag header", "move"), UiHint("right-click header", "collapse"),
        )
        val logger = LoggerFactory.getLogger(GsmClickGuiScreen::class.java)
    }
}

private const val PANEL_HEADER_HEIGHT = 27f
private const val PANEL_ROW_STEP = 28f
private const val MIN_PANEL_BODY = PANEL_ROW_STEP + 8f
private const val PANEL_GAP = 8f
private const val PANEL_EDGE_MARGIN = 6f
private const val PANEL_ROW_INSET = 5f
private const val PANEL_ROW_TOP = 4f
private const val PANEL_ROW_GAP = 2f
private const val SCROLLBAR_CLEARANCE = 2f
private const val HINT_CENTER_OFFSET = 19f
private const val HINT_PANEL_GAP = 8f
internal const val PANEL_SCROLL_TRACK_INSET = UiTheme.panelRadius

internal fun clickGuiHintTop(footerY: Float): Float = footerY - HINT_CENTER_OFFSET - UiDraw.HINT_HEIGHT / 2

internal fun panelViewportBottom(top: Float, footerY: Float): Float = maxOf(top, clickGuiHintTop(footerY) - HINT_PANEL_GAP)

internal fun panelContentHeight(rowCount: Int): Float = rowCount * PANEL_ROW_STEP + PANEL_ROW_TOP * 2

private fun settingsAffordance(feature: Feature, row: UiRect): UiRect? =
    if (feature.settings.isEmpty() || row.w < 50f) null else UiRect(row.right - 24f, row.y, 24f, row.h)

internal fun panelRowRect(body: UiRect, index: Int, offset: Float, scrollable: Boolean): UiRect {
    val rightPadding = if (scrollable) UiScroll.HIT_WIDTH + SCROLLBAR_CLEARANCE else PANEL_ROW_INSET
    val width = (body.w - PANEL_ROW_INSET - rightPadding).coerceAtLeast(0f)
    return UiRect(body.x + PANEL_ROW_INSET, body.y + PANEL_ROW_TOP + index * PANEL_ROW_STEP - offset, width, PANEL_ROW_STEP - PANEL_ROW_GAP)
}

internal fun clampPanelX(x: Float, panelWidth: Float, screenWidth: Float): Float {
    val maxX = screenWidth - panelWidth - UiScroll.HIT_WIDTH - SCROLLBAR_CLEARANCE
    return x.coerceIn(PANEL_EDGE_MARGIN, maxX.coerceAtLeast(PANEL_EDGE_MARGIN))
}

private fun minPanelBody(desired: Float) = minOf(MIN_PANEL_BODY, desired)

internal fun scrollablePanelBounds(
    x: Float, top: Float, width: Float, viewportHeight: Float, desiredBodies: List<Float>,
): List<Pair<UiRect, Float>> {
    val minHeight = desiredBodies.size * PANEL_HEADER_HEIGHT + (desiredBodies.size - 1) * PANEL_GAP +
        desiredBodies.fold(0f) { height, desired -> height + minPanelBody(desired) }
    return defaultPanelBounds(x, top, width, maxOf(viewportHeight, minHeight), desiredBodies)
}

internal fun defaultPanelBounds(
    x: Float, top: Float, width: Float, height: Float, desiredBodies: List<Float>,
): List<Pair<UiRect, Float>> {
    if (desiredBodies.isEmpty()) return emptyList()
    val gap = minOf(PANEL_GAP, height / (desiredBodies.size * 5))
    val available = height - gap * (desiredBodies.size - 1)
    val headerHeight = minOf(PANEL_HEADER_HEIGHT, available / desiredBodies.size)
    val bodySpace = (available - headerHeight * desiredBodies.size).coerceAtLeast(0f)
    val minHeight = desiredBodies.fold(0f) { total, desired -> total + minPanelBody(desired) }
    val minScale = if (minHeight == 0f) 0f else (bodySpace / minHeight).coerceAtMost(1f)
    val extraHeight = desiredBodies.sum() - minHeight
    val extraScale = if (extraHeight == 0f) 0f else ((bodySpace - minHeight) / extraHeight).coerceIn(0f, 1f)
    var y = top
    return desiredBodies.map { desired ->
        val header = UiRect(x, y, width, headerHeight)
        val minBody = minPanelBody(desired)
        val body = minBody * minScale + (desired - minBody) * extraScale
        y = header.bottom + body + gap
        header to body
    }
}
