package dev.gsm.ui.screen

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.config.SettingEntry
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.features.general.GsmSettings
import dev.gsm.ui.UiSearchFilter
import dev.gsm.ui.hud.GsmHudEditorScreen
import dev.gsm.ui.skija.Direction
import dev.gsm.ui.skija.SkijaFonts
import dev.gsm.ui.skija.UiAnim
import dev.gsm.ui.skija.UiDraw
import dev.gsm.ui.skija.UiIcon
import dev.gsm.ui.skija.UiRect
import dev.gsm.ui.skija.UiScroll
import dev.gsm.ui.skija.UiTextInput
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.icon
import dev.gsm.util.ColorUtil
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import kotlin.math.floor

class GsmConfigScreen(parent: Screen? = null, focus: Feature? = null, query: String = "") : GsmSkijaScreen("generic skyblock mod", parent) {
    private data class SearchResult(
        val feature: Feature, val settings: List<SettingEntry>, val matchedSettings: List<SettingEntry>,
    ) {
        val visible get() = matchedSettings.isEmpty() || matchedSettings.any { it.visibleWhen() }
        val summary get() = matchedSettings.asSequence().filter { it.visibleWhen() }.joinToString(", ") { it.name.lowercase() }
    }
    private data class Button(val bounds: UiRect, val activate: () -> Unit)
    private data class Card(val result: SearchResult, val box: UiRect)

    private val search = UiTextInput(query)
    private val sideScroll = UiScroll()
    private val contentScroll = UiScroll()
    private val featurePane = FeaturePane(::applyUiMode) { minecraft.gui.setScreen(GsmHudEditorScreen(this, it)) }
    private val sideButtons = mutableListOf<Button>()
    private val contentButtons = mutableListOf<Button>()
    private val toggleAnimations = mutableMapOf<Feature, Float>()
    private var resultsQuery: String? = null
    private var resultsSource = emptyList<Feature>()
    private var results = emptyList<SearchResult>()
    private var resultsByCategory = emptyMap<Category, List<SearchResult>>()
    private var listed = emptyList<SearchResult>()
    private var cards = emptyList<Card>()
    private var category = focus?.category ?: lastCategory
    private var selected: Feature? = focus
    private val displayedFeature = DisplayedFeatureState<Feature>(featurePane::finish)
    private val shown get() = displayedFeature.current
    private var split = false
    private var cursor: Int? = null
    private var searchBox = UiRect(0f, 0f, 0f, 0f)
    private var backBox = searchBox
    private var sideViewport = searchBox
    private var contentViewport = searchBox
    private var hudButton = searchBox
    private var settingsButton = searchBox
    private var brandBox = searchBox
    private var searchWidth = HEADER_CONTROL
    private var sidebarWidth: Float? = null
    private var tooltip: String? = null
    private val searching get() = search.value.isNotBlank()
    private val listVisible get() = split || shown == null
    override val settingDragActive get() = featurePane.dragging

    override fun uiScale() = framedMenuScale()

    internal override fun draw(draw: UiDraw, seconds: Float) {
        draw(draw, seconds, UiRect(0f, 0f, uiWidth, uiHeight), GsmMod.features.features, GsmMod.config.lastSaveError)
    }

    internal fun draw(draw: UiDraw, seconds: Float, screen: UiRect, features: List<Feature>, saveError: String?) {
        val frame = MenuCards.frame(screen)
        val expandedWidth = (frame.w * .22f).coerceIn(minOf(112f, frame.w * .37f), MAX_SIDEBAR)
        val targetWidth = if (sidebarCollapsed) COLLAPSED_SIDEBAR else expandedWidth
        val width = sidebarWidth?.let { UiAnim.approach(it, targetWidth, seconds, SIDEBAR_ANIMATION_RATE) } ?: targetWidth
        sidebarWidth = width
        val collapse = ((expandedWidth - width) / (expandedWidth - COLLAPSED_SIDEBAR)).coerceIn(0f, 1f)
        val sidebar = UiRect(frame.x, frame.y, width, frame.h)
        val main = UiRect(sidebar.right, frame.y, frame.w - width, frame.h)
        val header = main.copy(h = MenuCards.HEADER_HEIGHT)
        val content = UiRect(main.x, header.bottom, main.w, (main.h - MenuCards.HEADER_HEIGHT).coerceAtLeast(0f))
        draw.shadow(frame, UiTheme.frameRadius)
        draw.outlined(frame, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        draw.clipped(frame.inset(draw.hairline), UiTheme.frameRadius - draw.hairline) { draw.fill(sidebar, UiTheme.frame) }
        draw.rule(sidebar.right, frame.y, frame.bottom)
        draw.border(frame, UiTheme.outline, UiTheme.frameRadius)

        updateSearchResults(features)
        val categoryResults = resultsByCategory[category].orEmpty()
        listed = if (searching) results.filter(SearchResult::visible) else categoryResults
        split = showsListWithSettings(content.w, searching, listed.size)
        val feature = shownFeature(split, selected, listed.map { it.feature })
        displayedFeature.show(feature)
        val settings = listed.firstOrNull { it.feature === feature }?.settings.orEmpty()
        val splitLayout = if (split) configSplitLayout(content) else null

        draw.withHoverSuppressed(featurePane.hasActivePopup) {
            drawHeaderActions(draw, header, seconds)
            drawBrand(draw, sidebar, header.cy, collapse, expandedWidth)
            drawLocation(draw, header)
            saveError?.let { message ->
                val x = header.x + FeaturePane.PADDING
                draw.text(message.lowercase().trimEnd('.'), x, header.bottom - 7, UiTheme.error, UiTheme.smallSize, searchBox.x - 12 - x)
            }
            drawSidebar(draw, sidebar, seconds, collapse)
            if (splitLayout != null && feature != null) {
                drawResults(draw, splitLayout.list, seconds)
            } else if (feature == null) {
                drawResults(draw, content, seconds)
            } else {
                contentButtons.clear()
            }
        }
        if (feature != null) {
            val pane = splitLayout?.pane ?: content
            featurePane.draw(draw, feature, settings, pane, screen, seconds, drawOverlay = false)
            featurePane.overlay(draw)
        }
        tooltip?.let { draw.tooltip(it, screen) }
    }

    private fun drawHeaderActions(draw: UiDraw, header: UiRect, seconds: Float) {
        val size = HEADER_CONTROL
        settingsButton = UiRect(header.right - FeaturePane.PADDING - size, header.cy - size / 2, size, size)
        hudButton = settingsButton.copy(x = settingsButton.x - HEADER_GAP - size)
        val expanded = search.active || search.value.isNotEmpty()
        val openWidth = minOf(SEARCH_WIDTH, header.w * .4f).coerceAtLeast(size)
        searchWidth = UiAnim.approach(searchWidth, if (expanded) openWidth else size, seconds, SEARCH_ANIMATION_RATE).coerceIn(size, openWidth)
        val open = if (openWidth > size) (searchWidth - size) / (openWidth - size) else 1f
        searchBox = UiRect(hudButton.x - HEADER_GAP - searchWidth, header.cy - size / 2, searchWidth, size)
        val hovered = draw.hovered(searchBox)
        if (hovered && open < 1f) {
            draw.fill(searchBox, ColorUtil.scaleAlpha(if (draw.pressed) UiTheme.pressed else UiTheme.hover, 1f - open), UiTheme.controlRadius)
        }
        draw.faded(searchBox, open) { draw.fill(searchBox, UiTheme.input, UiTheme.controlRadius) }
        val iconColor = if (search.active || hovered) UiTheme.text else UiTheme.secondary
        draw.search(searchBox.x + size / 2 + (SEARCH_ICON_X - size / 2) * open, searchBox.cy, iconColor)
        val field = UiRect(searchBox.x + SEARCH_TEXT_INSET, searchBox.y, searchBox.w - SEARCH_TEXT_INSET, searchBox.h)
        val placeholderFits = UiTextInput.content(field).w >= SkijaFonts.measureWidth(SEARCH_PLACEHOLDER, UiTheme.bodySize)
        draw.faded(searchBox, ((open - SEARCH_TEXT_DELAY) / (1f - SEARCH_TEXT_DELAY)).coerceIn(0f, 1f)) {
            search.draw(draw, field, if (placeholderFits) SEARCH_PLACEHOLDER else "", background = false)
        }
        iconButton(draw, hudButton, UiIcon.HUD, active = false)
        iconButton(draw, settingsButton, UiIcon.SETTINGS, active = selected === GsmSettings && !searching)
        tooltip = when {
            draw.hovered(hudButton) -> "hud editor"
            draw.hovered(settingsButton) -> "settings"
            !expanded && hovered -> "search"
            else -> null
        }
    }

    private fun drawBrand(draw: UiDraw, sidebar: UiRect, cy: Float, collapse: Float, expandedWidth: Float) {
        brandBox = UiRect(sidebar.x + SIDE_INSET, cy - BRAND_HEIGHT / 2, sidebar.w - SIDE_INSET * 2, BRAND_HEIGHT)
        draw.rowHover(brandBox, radius = UiTheme.cardRadius)
        draw.clipped(brandBox) {
            if (collapse < 1f) {
                val room = expandedWidth - SIDE_INSET * 2 - BRAND_PADDING * 2
                val natural = SkijaFonts.measureWidth(BRAND, UiTheme.modalTitleSize, strong = true)
                val size = if (natural > room) floor(UiTheme.modalTitleSize * room / natural * 2) / 2 else UiTheme.modalTitleSize
                draw.text(BRAND, brandBox.x + BRAND_PADDING, cy, ColorUtil.scaleAlpha(UiTheme.accent, 1f - collapse), size, strong = true)
            }
            if (collapse > 0f) {
                val collapsedBox = brandBox.copy(w = COLLAPSED_SIDEBAR - SIDE_INSET * 2)
                draw.centered(SHORT_BRAND, collapsedBox, ColorUtil.scaleAlpha(UiTheme.accent, collapse), UiTheme.modalTitleSize, strong = true)
            }
        }
        if (draw.hovered(brandBox)) tooltip = if (sidebarCollapsed) "expand sidebar" else "collapse sidebar"
    }

    private fun iconButton(draw: UiDraw, box: UiRect, icon: UiIcon, active: Boolean) {
        val hovered = draw.hovered(box)
        when {
            active -> draw.fill(box, UiTheme.accent(ACTIVE_TINT), UiTheme.controlRadius)
            hovered -> draw.fill(box, if (draw.pressed) UiTheme.pressed else UiTheme.hover, UiTheme.controlRadius)
        }
        draw.icon(icon, box.cx, box.cy, if (active) UiTheme.accent else if (hovered) UiTheme.text else UiTheme.secondary)
    }

    private fun drawLocation(draw: UiDraw, header: UiRect) {
        val feature = shown.takeUnless { split }
        val left = header.x + FeaturePane.PADDING
        val textRight = searchBox.x - 12
        if (feature == null) {
            backBox = UiRect(0f, 0f, 0f, 0f)
            val label = if (searching) "search" else category.uiName.lowercase()
            val summary = when {
                !searching -> ""
                listed.size == 1 -> "1 result"
                else -> "${listed.size} results"
            }
            MenuCards.title(draw, label, summary, left, header.cy, textRight)
            return
        }
        val crumb = feature.category.uiName.lowercase()
        val crumbWidth = SkijaFonts.measureWidth(crumb, UiTheme.bodySize)
        val backWidth = minOf(crumbWidth + 36, ((textRight - left) * 0.48f).coerceAtLeast(24f))
        backBox = UiRect(left - 6, header.cy - 14, backWidth, 28f)
        val hovered = draw.hovered(backBox)
        if (hovered) draw.fill(backBox, if (draw.pressed) UiTheme.pressed else UiTheme.selected, UiTheme.controlRadius)
        draw.chevron(backBox.x + 12, backBox.cy, Direction.LEFT, if (hovered) UiTheme.text else UiTheme.secondary)
        draw.text(crumb, backBox.x + 24, header.cy + .5f, if (hovered) UiTheme.text else UiTheme.secondary, maxWidth = backBox.w - 28)
        val nameX = backBox.right + 10
        draw.rule(backBox.right + 2, header.cy - 8, header.cy + 8, UiTheme.outline)
        draw.title(feature.name.lowercase(), nameX, header.cy, textRight - nameX)
    }

    private fun updateSearchResults(features: List<Feature>) {
        val query = search.value
        if (resultsQuery == query && resultsSource == features) return
        results = UiSearchFilter.features(features, query).map { feature ->
            SearchResult(feature, UiSearchFilter.settings(feature, query), UiSearchFilter.matchedSettings(feature, query))
        }
        resultsByCategory = results.groupBy { it.feature.category }
        resultsSource = features
        resultsQuery = query
    }

    private fun drawSidebar(draw: UiDraw, box: UiRect, seconds: Float, collapse: Float) {
        sideButtons.clear()
        val layout = configSidebarLayout(box)
        val rowStep = layout.rowStep
        val onSettings = selected === GsmSettings
        sideViewport = layout.viewport
        var y = sideViewport.y + 4 - sideScroll.layout(sideViewport, layout.contentHeight, seconds, trackInset = UiTheme.frameRadius)
        draw.clipped(sideViewport) {
            for (entry in Category.entries) {
                val row = configSidebarRow(box, y, rowStep, scrolls = layout.contentHeight > sideViewport.h)
                if (sideViewport.intersects(row)) {
                    val active = entry == category && !searching && !onSettings
                    val matches = if (searching) resultsByCategory[entry].orEmpty().count { it.visible } else 0
                    val label = entry.uiName.lowercase()
                    navRow(draw, row, entry.icon, label, active, if (matches > 0) "$matches" else "", box.x + COLLAPSED_SIDEBAR / 2, collapse)
                    if (collapse > .5f && draw.hovered(row)) tooltip = label
                    sideButtons += Button(row) { openCategory(entry) }
                }
                y += rowStep
            }
        }
        sideScroll.draw(draw)
    }


    private fun navRow(
        draw: UiDraw, row: UiRect, icon: UiIcon, label: String, active: Boolean, trailing: String, centerX: Float, collapse: Float,
    ) {
        val hovered = draw.hovered(row)
        if (active) draw.fill(row, UiTheme.accent(ACTIVE_TINT), UiTheme.cardRadius) else draw.rowHover(row, radius = UiTheme.cardRadius)
        val color = if (active || hovered) UiTheme.text else UiTheme.secondary
        val iconX = row.x + NAV_ICON_X
        draw.icon(icon, iconX + (centerX - iconX) * collapse, row.cy, if (active) UiTheme.accent else color)
        if (collapse >= 1f) return
        val textX = row.x + NAV_TEXT_X
        val fade = 1f - collapse
        draw.clipped(row) {
            val trailingX = if (trailing.isEmpty()) row.right - 10
                else draw.textRight(trailing, row.right - 12, row.cy + .5f, ColorUtil.scaleAlpha(UiTheme.muted, fade), UiTheme.smallSize, mono = true)
            val maxWidth = if (collapse > 0f) Float.POSITIVE_INFINITY else trailingX - textX - 6
            draw.text(label, textX, row.cy, ColorUtil.scaleAlpha(color, fade), maxWidth = maxWidth, strong = active)
        }
    }

    private fun layoutCards(width: Float): List<Card> {
        val columns = MenuCards.columns(width)
        val cardWidth = MenuCards.columnWidth(width, columns)
        var top = 0f
        return listed.chunked(columns).flatMap { row ->
            val height = if (row.all { it.matchedSettings.isEmpty() }) MenuCards.CARD_HEIGHT else MenuCards.CARD_HEIGHT + 17
            val placed = row.mapIndexed { column, result ->
                Card(result, UiRect(column * (cardWidth + MenuCards.CARD_GAP), top, cardWidth, height))
            }
            top += height + MenuCards.CARD_GAP
            placed
        }
    }

    private fun drawResults(draw: UiDraw, box: UiRect, seconds: Float) {
        contentButtons.clear()
        val layout = configListLayout(box)
        val left = layout.cards.x
        val right = layout.cards.right
        contentViewport = layout.viewport
        cards = layoutCards(right - left)
        val contentHeight = cards.lastOrNull()?.let { it.box.bottom + MenuCards.CARD_GAP + 6 } ?: 0f
        val top = contentViewport.y + 2 - contentScroll.layout(contentViewport, contentHeight, seconds, trackInset = UiTheme.frameRadius)
        draw.clipped(contentViewport) {
            if (listed.isEmpty()) {
                val message = if (searching) "no matches" else "no features in this category"
                draw.text(message, left, top + 18, UiTheme.secondary, maxWidth = right - left)
            }
            for ((index, placed) in cards.withIndex()) {
                val feature = placed.result.feature
                val card = placed.box.copy(x = left + placed.box.x, y = top + placed.box.y)
                if (!contentViewport.intersects(card)) continue
                val inner = card.x + MenuCards.CARD_PADDING
                val innerRight = card.right - MenuCards.CARD_PADDING
                val hasSettings = feature.settings.isNotEmpty()
                val chevronColumn = if (split || !hasSettings) 0f else CHEVRON_COLUMN
                val toggleHit = MenuCards.toggleHit(card, chevronColumn)
                val overToggle = feature.toggleable && draw.hovered(toggleHit)
                val over = draw.hovered(card) && !overToggle
                val textRight = if (feature.toggleable) toggleHit.x else innerRight - chevronColumn
                val textWidth = textRight - inner - 6
                MenuCards.surface(draw, card, interactive = !overToggle)
                if (split && feature === shown) draw.fill(card, UiTheme.accent(ACTIVE_TINT), UiTheme.cardRadius)
                if (!split && cursor == index) draw.border(card, UiTheme.accent, UiTheme.cardRadius)
                val name = feature.name.lowercase()
                val nameWidth = SkijaFonts.measureWidth(name, UiTheme.bodySize, strong = true)
                val enabledAmount = if (feature.toggleable) {
                    val target = if (feature.enabled) 1f else 0f
                    UiAnim.approach(toggleAnimations[feature] ?: target, target, seconds).also { toggleAnimations[feature] = it }
                } else 1f
                val nameColor = UiTheme.blend(UiTheme.secondary, UiTheme.text, enabledAmount)
                MenuCards.text(draw, card, name, feature.description.lowercase().trimEnd('.'), nameColor, textRight)
                if (searching) {
                    draw.text(feature.category.uiName.lowercase(), inner + nameWidth + 10, card.y + 22.5f, UiTheme.muted, UiTheme.smallSize,
                        textWidth - nameWidth - 10)
                }
                val matchingSettings = placed.result.summary
                if (matchingSettings.isNotEmpty()) {
                    draw.text(matchingSettings, inner, card.y + 57, UiTheme.secondary, UiTheme.smallSize, textWidth)
                }
                if (hasSettings && !split) draw.chevron(innerRight - 4, card.cy, Direction.RIGHT, if (over) UiTheme.text else UiTheme.muted)
                if (feature.toggleable) {
                    MenuCards.toggle(draw, toggleHit, enabledAmount)
                    contentButtons += Button(toggleHit) { toggleFeature(feature) }
                }
                contentButtons += Button(card) { activate(feature) }
            }
        }
        contentScroll.draw(draw)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean =
        click(toUi(event.x()), toUi(event.y()), event.button())

    internal fun click(x: Float, y: Float, button: Int): Boolean {
        if (shown != null && featurePane.clickPopup(x, y, button)) return true
        if (button != InputConstants.MOUSE_BUTTON_LEFT) return false
        if (searchBox.contains(x, y)) {
            featurePane.finish()
            search.focus(x, UiTextInput.content(searchBox, icon = true))
            search.active = true
            return true
        }
        search.active = false
        if (brandBox.contains(x, y)) {
            sidebarCollapsed = !sidebarCollapsed
            return true
        }
        if (shown != null && featurePane.click(x, y)) {
            return true
        }
        when {
            shown != null && backBox.contains(x, y) -> returnToList()
            hudButton.contains(x, y) -> minecraft.gui.setScreen(GsmHudEditorScreen(this))
            settingsButton.contains(x, y) -> openCategory(GsmSettings.category, GsmSettings)
            sideScroll.click(x, y) -> Unit
            sideViewport.contains(x, y) -> return activateAt(sideButtons, x, y)
            listVisible && resultsQuery == search.value && contentScroll.click(x, y) -> Unit
            listVisible && resultsQuery == search.value && contentViewport.contains(x, y) -> return activateAt(contentButtons, x, y)
            else -> return false
        }
        return true
    }

    private fun activateAt(buttons: List<Button>, x: Float, y: Float): Boolean {
        val button = buttons.firstOrNull { it.bounds.contains(x, y) } ?: return false
        button.activate()
        return true
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val px = toUi(x)
        val py = toUi(y)
        return (shown != null && featurePane.wheel(px, py, scrollY)) || sideScroll.wheel(px, py, scrollY) ||
            (listVisible && resultsQuery == search.value && contentScroll.wheel(px, py, scrollY))
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val y = toUi(event.y())
        return (shown != null && featurePane.drag(toUi(event.x()), y)) || sideScroll.drag(y) || contentScroll.drag(y)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val pane = featurePane.release()
        val sidebar = sideScroll.release()
        val content = contentScroll.release()
        return pane || sidebar || content
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        if (shown != null && featurePane.key(event)) return true
        if (listVisible && resultsQuery == search.value && moveCursor(event)) return true
        if (search.active) {
            if (event.isEscape && search.value.isEmpty()) {
                search.active = false
                return true
            }
            if (event.isEscape) {
                search.replace("")
                searchChanged()
                return true
            }
            if (event.isConfirmation || event.key() == InputConstants.KEY_TAB) {
                search.active = false
                return true
            }
            val before = search.value
            if (search.key(event)) {
                if (before != search.value) searchChanged()
                return true
            }
        }
        if (event.isEscape && selected != null && !split) {
            returnToList()
            return true
        }
        return super.keyPressed(event)
    }

    private fun moveCursor(event: KeyEvent): Boolean {
        val step = when (event.key()) {
            InputConstants.KEY_DOWN -> 1
            InputConstants.KEY_UP -> -1
            else -> 0
        }
        if (step != 0 && listed.isNotEmpty()) {
            val current = if (split) listed.indexOfFirst { it.feature === shown }.takeIf { it >= 0 } else cursor
            val next = nextCursor(current, step, listed.size)
            if (split) selectFeature(listed[next].feature) else cursor = next
            cards.getOrNull(next)?.let { contentScroll.reveal(it.box.y, it.box.bottom + MenuCards.CARD_GAP + 8) }
            return true
        }
        if (!event.isConfirmation) return false
        val target = cursor?.let(listed::getOrNull) ?: listed.singleOrNull()?.takeIf { searching } ?: return false
        activate(target.feature)
        return true
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (shown != null && featurePane.type(event)) return true
        if (!search.active && event.isAllowedChatCharacter && event.codepointAsString().isNotBlank()) search.active = true
        if (!search.type(event)) return false
        searchChanged()
        return true
    }

    override fun removed() {
        search.active = false
        featurePane.finish()
        sideScroll.release()
        contentScroll.release()
        saveConfig()
        super.removed()
    }

    private fun searchChanged() {
        selectCategory(category)
    }

    private fun openCategory(next: Category, focus: Feature? = null) {
        if (search.value.isNotEmpty()) {
            search.replace("")
        }
        selectCategory(next, focus)
    }

    private fun selectCategory(next: Category, focus: Feature? = null) {
        displayedFeature.show(null)
        category = next
        lastCategory = next
        selected = focus
        cursor = null
        listed = emptyList()
        contentButtons.clear()
        contentScroll.reset()
        if (focus != null) featurePane.resetScroll()
    }

    private fun returnToList() {
        displayedFeature.show(null)
        selected = null
    }

    private fun toggleFeature(feature: Feature) {
        feature.enabled = !feature.enabled
        saveConfig()
    }

    private fun activate(feature: Feature) {
        if (feature.settings.isEmpty() && !split) toggleFeature(feature) else selectFeature(feature)
    }

    private fun selectFeature(feature: Feature) {
        if (!split) search.active = false
        if (shown !== feature) displayedFeature.show(null)
        category = feature.category
        selected = feature
        featurePane.resetScroll()
    }

    private companion object {
        const val SIDE_PADDING = 12f
        const val SEARCH_WIDTH = 260f
        const val HEADER_CONTROL = 32f
        const val HEADER_GAP = 6f
        const val SEARCH_ANIMATION_RATE = 16f
        const val SEARCH_ICON_X = 13f
        const val SEARCH_TEXT_INSET = 18f
        const val SEARCH_TEXT_DELAY = .3f
        const val SEARCH_PLACEHOLDER = "search"
        const val SIDEBAR_ANIMATION_RATE = 16f
        const val COLLAPSED_SIDEBAR = 64f
        const val BRAND_PADDING = 12f
        const val MAX_SIDEBAR = 208f
        const val BRAND_HEIGHT = 36f
        const val NAV_ICON_X = 20f
        const val NAV_TEXT_X = 38f
        const val SHORT_BRAND = "GSM"
        const val BRAND = "Generic Skyblock Mod"
        const val ACTIVE_TINT = 0x26
        const val CHEVRON_COLUMN = 18f
    }
}

private var lastCategory = Category.GENERAL
private var sidebarCollapsed = true

private const val LIST_CARD_WIDTH = 300f
private const val SIDE_INSET = 8f
private const val MIN_SIDE_ROW_STEP = 34f
private const val MAX_SIDE_ROW_STEP = 46f

internal data class ConfigSidebarLayout(val viewport: UiRect, val rowStep: Float, val contentHeight: Float)

internal fun configSidebarLayout(box: UiRect): ConfigSidebarLayout {
    val available = (box.h - MenuCards.HEADER_HEIGHT - SIDE_INSET).coerceAtLeast(0f)
    val categoryCount = Category.entries.size
    val maxStep = (available / 3).coerceIn(24f, MAX_SIDE_ROW_STEP)
    val minStep = minOf(MIN_SIDE_ROW_STEP, maxStep)
    val step = floor((available - 8) / categoryCount).coerceIn(minStep, maxStep)
    val viewport = UiRect(box.x, box.y + MenuCards.HEADER_HEIGHT, box.w, available)
    return ConfigSidebarLayout(viewport, step, categoryCount * step + 8)
}

internal const val LIST_WITH_SETTINGS_MIN_WIDTH = 640f

internal fun showsListWithSettings(contentWidth: Float, searching: Boolean, featureCount: Int): Boolean =
    !searching && featureCount > 0 && contentWidth >= LIST_WITH_SETTINGS_MIN_WIDTH

internal fun <T> shownFeature(listWithSettings: Boolean, selected: T?, listed: List<T>): T? =
    selected?.takeIf { it in listed } ?: listed.firstOrNull().takeIf { listWithSettings }

internal fun nextCursor(current: Int?, step: Int, size: Int): Int =
    if (current == null) (if (step > 0) 0 else size - 1) else (current + step).coerceIn(0, size - 1)

internal data class ConfigSplitLayout(val list: UiRect, val pane: UiRect)

internal fun configSplitLayout(content: UiRect): ConfigSplitLayout {
    val list = content.copy(w = minOf(LIST_CARD_WIDTH + FeaturePane.PADDING * 2, content.w))
    val pane = UiRect(list.right, content.y, (content.right - list.right).coerceAtLeast(0f), content.h)
    return ConfigSplitLayout(list, pane)
}

internal data class ConfigListLayout(val viewport: UiRect, val cards: UiRect)

internal fun configListLayout(box: UiRect): ConfigListLayout {
    val viewport = box.copy(h = (box.h - 6).coerceAtLeast(0f))
    val left = minOf(FeaturePane.PADDING, box.w)
    val right = maxOf(FeaturePane.PADDING, UiScroll.CONTENT_GUTTER)
    val cards = UiRect(box.x + left, box.y + 2, (box.w - left - right).coerceAtLeast(0f), viewport.h)
    return ConfigListLayout(viewport, cards)
}

internal fun configSidebarRow(sidebar: UiRect, y: Float, step: Float, scrolls: Boolean): UiRect {
    val right = if (scrolls) maxOf(SIDE_INSET, UiScroll.CONTENT_GUTTER) else SIDE_INSET
    return UiRect(sidebar.x + SIDE_INSET, y + 2, (sidebar.w - SIDE_INSET - right).coerceAtLeast(0f), (step - 4).coerceAtLeast(0f))
}

internal class DisplayedFeatureState<T>(private val finish: () -> Unit) {
    var current: T? = null
        private set

    fun show(feature: T?) {
        if (current === feature) return
        finish()
        current = feature
    }
}
