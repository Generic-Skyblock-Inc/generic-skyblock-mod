package dev.gsm.ui.screen

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.config.SettingEntry
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.features.hud.InventoryHud
import dev.gsm.features.render.Viewmodel
import dev.gsm.features.render.ViewmodelPreview
import dev.gsm.features.settings.GsmSettings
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
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

class GsmConfigScreen(parent: Screen? = null, focus: Feature? = null, query: String = "") : GsmSkijaScreen("Generic Skyblock Mod", parent) {
    private data class SearchResult(val feature: Feature, val matchedSettings: List<SettingEntry>) {
        val visible get() = matchedSettings.isEmpty() || matchedSettings.any { it.visibleWhen() }
        val summary get() = matchedSettings.asSequence().filter { it.visibleWhen() }.joinToString(", ") { it.name }
    }
    private data class Button(val bounds: UiRect, val activate: () -> Unit)
    private data class Card(val result: SearchResult, val box: UiRect)
    private data class SearchSection(val category: Category, val header: UiRect, val results: List<SearchResult>, val collapsed: Boolean)
    private data class CardLayout(val sections: List<SearchSection>, val cards: List<Card>, val contentHeight: Float)

    private val search = UiTextInput(query)
    private val sideScroll = UiScroll()
    private val contentScroll = UiScroll()
    private val featurePane = FeaturePane { minecraft.gui.setScreen(GsmHudEditorScreen(this, it)) }
    private val sideButtons = mutableListOf<Button>()
    private val contentButtons = mutableListOf<Button>()
    private val toggleAnimations = mutableMapOf<Feature, Float>()
    private val collapsedSearchCategories = mutableSetOf<Category>()
    private var resultsQuery: String? = null
    private var resultsSource = emptyList<Feature>()
    private var results = emptyList<SearchResult>()
    private var resultsByCategory = emptyMap<Category, List<SearchResult>>()
    private var listed = emptyList<SearchResult>()
    private var cards = emptyList<Card>()
    private var category = focus?.category ?: lastCategory
    private var selected: Feature? = focus ?: lastFeature?.takeIf { query.isEmpty() && it.category == category }
    private var revealSelected = selected != null
    private val displayedFeature = DisplayedFeatureState<Feature>(featurePane::finish)
    private val shown get() = displayedFeature.current
    private var split = false
    private var cursor: Int? = null
    private var searchBox = UiRect(0f, 0f, 0f, 0f)
    private var searchFieldBox = searchBox
    private var searchClearBox = searchBox
    private var modalBox = searchBox
    private var modalCloseBox = searchBox
    private var backBox = searchBox
    private var paneToggle = searchBox
    private var sideViewport = searchBox
    private var contentViewport = searchBox
    private var hudButton = searchBox
    private var settingsButton = searchBox
    private var brandBox = searchBox
    private var previewBox = searchBox
    private var searchWidth = HEADER_CONTROL
    private var sidebarWidth: Float? = null
    private var tooltip: String? = null
    private val searching get() = search.value.isNotBlank()
    private val searchModalOpen get() = searching && shown != null
    private val listVisible get() = split || shown == null
    override val settingDragActive get() = featurePane.dragging

    override fun uiScale() = framedMenuScale()

    private fun currentClient(): Minecraft? = Minecraft.getInstance()

    private fun hasLivePlayer(): Boolean = currentClient()?.player != null

    override fun extractOverUi(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, scale: Float) {
        val well = previewBox
        ViewmodelPreview.showOn(takeIf { shown === Viewmodel && well.w > 0f })
        if (well.w <= 0f || well.h <= 0f || featurePane.hasActivePopup) return
        val guiScale = minecraft.window.guiScale.coerceAtLeast(1)
        val guiPerUi = scale / guiScale
        val x = well.x * guiPerUi
        val y = well.y * guiPerUi
        val w = well.w * guiPerUi
        val h = well.h * guiPerUi
        if (shown === Viewmodel) {
            graphics.nextStratum()
            ViewmodelPreview.drawPicture(graphics, x.roundToInt(), y.roundToInt(), (x + w).roundToInt(), (y + h).roundToInt())
            return
        }
        val x0 = ceil(x).toInt() + 1
        val y0 = ceil(y).toInt() + 1
        val x1 = floor(x + w).toInt() - 1
        val y1 = floor(y + h).toInt() - 1
        if (x1 <= x0 || y1 <= y0) return
        graphics.nextStratum()
        graphics.enableScissor(x0, y0, x1, y1)
        try {
            InventoryHud.drawLivePreview(graphics, x, y, w, h)
        } finally {
            graphics.disableScissor()
        }
    }

    internal override fun draw(draw: UiDraw, seconds: Float) {
        draw(draw, seconds, UiRect(0f, 0f, uiWidth, uiHeight), GsmMod.features.features, GsmMod.config.lastSaveError)
    }

    internal fun draw(draw: UiDraw, seconds: Float, screen: UiRect, features: List<Feature>, saveError: String?) {
        previewBox = UiRect(0f, 0f, 0f, 0f)
        paneToggle = previewBox
        updateSearchResults(features)
        val categoryResults = resultsByCategory[category].orEmpty()
        listed = if (searching) results.filter(SearchResult::visible) else categoryResults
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
        split = showsListWithSettings(content.w, searching, listed.size)
        val openable = if (searching) results else categoryResults
        val feature = shownFeature(split, selected, openable.map { it.feature })
        displayedFeature.show(feature)
        val matches = openable.firstOrNull { it.feature === feature }?.matchedSettings.orEmpty()
        val splitLayout = if (split) configSplitLayout(content) else null
        val searchModal = feature.takeIf { searching && it != null }
        val nonSplitFeature = feature.takeIf { !searching && !split }
        val modalOpen = searchModal != null

        draw.shadow(frame, UiTheme.frameRadius)
        draw.outlined(frame, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        draw.clipped(frame.inset(draw.hairline), UiTheme.frameRadius - draw.hairline) { draw.fill(sidebar, UiTheme.frame) }
        draw.rule(sidebar.right, frame.y, frame.bottom)
        draw.border(frame, UiTheme.outline, UiTheme.frameRadius)

        draw.withHoverSuppressed(modalOpen || featurePane.hasActivePopup) {
            drawHeaderActions(draw, header, seconds)
            drawBrand(draw, sidebar, header.cy, collapse, expandedWidth)
            drawLocation(draw, header, nonSplitFeature, seconds)
            saveError?.let { message ->
                val x = header.x + FeaturePane.PADDING
                draw.text(message.lowercase().trimEnd('.'), x, header.bottom - 7, UiTheme.error, UiTheme.smallSize, searchBox.x - 12 - x)
            }
            drawSidebar(draw, sidebar, seconds, collapse)
            if (splitLayout != null && feature != null) {
                drawResults(draw, splitLayout.list, seconds)
            } else if (searching || nonSplitFeature == null) {
                drawResults(draw, content, seconds)
            } else {
                contentButtons.clear()
            }
        }
        if (searchModal != null) {
            drawSearchModal(draw, searchModal, matches, frame, screen, seconds)
        } else {
            modalBox = UiRect(0f, 0f, 0f, 0f)
            modalCloseBox = modalBox
            if (feature != null) {
                val pane = splitLayout?.pane ?: content
                drawFeaturePane(draw, feature, matches, pane, screen, seconds)
            }
        }
        if (!modalOpen) tooltip?.let { draw.tooltip(it, screen) }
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
        draw.faded(searchBox, open) {
            draw.fill(searchBox, UiTheme.input, UiTheme.controlRadius)
            if (search.active) draw.border(searchBox, UiTheme.accent(0x90), UiTheme.controlRadius)
        }
        val iconColor = if (search.active || hovered) UiTheme.text else UiTheme.secondary
        draw.search(searchBox.x + size / 2 + (SEARCH_ICON_X - size / 2) * open, searchBox.cy, iconColor)
        val showClear = search.value.isNotEmpty() && open > .7f
        searchClearBox = if (showClear) UiRect(searchBox.right - 26f, searchBox.cy - 11f, 22f, 22f) else UiRect(0f, 0f, 0f, 0f)
        val trailingInset = if (showClear) 28f else 0f
        searchFieldBox = UiRect(searchBox.x + SEARCH_TEXT_INSET, searchBox.y, (searchBox.w - SEARCH_TEXT_INSET - trailingInset).coerceAtLeast(0f), searchBox.h)
        val placeholderFits = UiTextInput.content(searchFieldBox).w >= SkijaFonts.measureWidth(SEARCH_PLACEHOLDER, UiTheme.bodySize)
        draw.faded(searchBox, ((open - SEARCH_TEXT_DELAY) / (1f - SEARCH_TEXT_DELAY)).coerceIn(0f, 1f)) {
            search.draw(draw, searchFieldBox, if (placeholderFits) SEARCH_PLACEHOLDER else "", background = false)
            if (showClear) draw.close(searchClearBox)
        }
        iconButton(draw, hudButton, UiIcon.HUD_EDITOR, active = false)
        iconButton(draw, settingsButton, UiIcon.SETTINGS, active = category == Category.SETTINGS && !searching)
        tooltip = when {
            draw.hovered(hudButton) -> "HUD Editor"
            draw.hovered(settingsButton) -> "Settings"
            showClear && draw.hovered(searchClearBox) -> "Clear Search"
            !expanded && hovered -> "Search"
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
        if (draw.hovered(brandBox)) tooltip = if (sidebarCollapsed) "Expand Sidebar" else "Collapse Sidebar"
    }

    private fun iconButton(draw: UiDraw, box: UiRect, icon: UiIcon, active: Boolean) {
        val hovered = draw.hovered(box)
        when {
            active -> draw.fill(box, UiTheme.accent(ACTIVE_TINT), UiTheme.controlRadius)
            hovered -> draw.fill(box, if (draw.pressed) UiTheme.pressed else UiTheme.hover, UiTheme.controlRadius)
        }
        draw.icon(icon, box.cx, box.cy, if (active) UiTheme.accent else if (hovered) UiTheme.text else UiTheme.secondary)
    }

    private fun drawLocation(draw: UiDraw, header: UiRect, feature: Feature?, seconds: Float) {
        val left = header.x + FeaturePane.PADDING
        val textRight = searchBox.x - 12
        if (feature == null) {
            backBox = UiRect(0f, 0f, 0f, 0f)
            val label = if (searching) "Search" else category.uiName
            val summary = when {
                !searching -> ""
                listed.size == 1 -> "1 result"
                else -> "${listed.size} results"
            }
            MenuCards.title(draw, label, summary, left, header.cy, textRight)
            return
        }
        val crumb = feature.category.uiName
        val crumbWidth = SkijaFonts.measureWidth(crumb, UiTheme.bodySize)
        val backWidth = minOf(crumbWidth + 36, ((textRight - left) * 0.48f).coerceAtLeast(24f))
        backBox = UiRect(left - 6, header.cy - 14, backWidth, 28f)
        val hovered = draw.hovered(backBox)
        if (hovered) draw.fill(backBox, if (draw.pressed) UiTheme.pressed else UiTheme.selected, UiTheme.controlRadius)
        draw.chevron(backBox.x + 12, backBox.cy, Direction.LEFT, if (hovered) UiTheme.text else UiTheme.secondary)
        draw.text(crumb, backBox.x + 24, header.cy + .5f, if (hovered) UiTheme.text else UiTheme.secondary, maxWidth = backBox.w - 28)
        val nameX = backBox.right + 10
        draw.rule(backBox.right + 2, header.cy - 8, header.cy + 8, UiTheme.outline)
        drawFeatureTitle(draw, feature, nameX, header.cy, textRight - nameX, UiTheme.titleSize, seconds)
    }

    private fun drawFeatureTitle(draw: UiDraw, feature: Feature, x: Float, cy: Float, width: Float, size: Float, seconds: Float) {
        if (!feature.toggleable) {
            draw.title(feature.name, x, cy, width, size)
            return
        }
        val titleWidth = (width - UiTheme.toggleWidth - MenuCards.TOGGLE_HIT_MARGIN).coerceAtLeast(0f)
        draw.title(feature.name, x, cy, titleWidth, size)
        val toggleX = x + minOf(SkijaFonts.measureWidth(feature.name, size, strong = true), titleWidth)
        paneToggle = UiRect(toggleX, cy - 14, UiTheme.toggleWidth + MenuCards.TOGGLE_HIT_MARGIN * 2, 28f)
        MenuCards.toggle(draw, paneToggle, enabledAmount(feature, seconds))
    }

    private fun enabledAmount(feature: Feature, seconds: Float): Float {
        val target = if (feature.enabled) 1f else 0f
        return UiAnim.approach(toggleAnimations[feature] ?: target, target, seconds).also { toggleAnimations[feature] = it }
    }

    private fun updateSearchResults(features: List<Feature>) {
        val query = search.value
        if (resultsQuery == query && resultsSource == features) return
        results = UiSearchFilter.features(features, query).map { feature ->
            SearchResult(feature, UiSearchFilter.matchedSettings(feature, query))
        }
        resultsByCategory = results.groupBy { it.feature.category }
        resultsSource = features
        resultsQuery = query
    }

    private fun drawSidebar(draw: UiDraw, box: UiRect, seconds: Float, collapse: Float) {
        sideButtons.clear()
        val layout = configSidebarLayout(box)
        val rowStep = layout.rowStep
        sideViewport = layout.viewport
        var y = sideViewport.y + 4 - sideScroll.layout(sideViewport, layout.contentHeight, seconds, trackInset = UiTheme.frameRadius)
        draw.clipped(sideViewport) {
            for (entry in configSidebarCategories) {
                val row = configSidebarRow(box, y, rowStep, scrolls = layout.contentHeight > sideViewport.h)
                if (sideViewport.intersects(row)) {
                    val active = entry == category && !searching
                    val matches = if (searching) resultsByCategory[entry].orEmpty().count { it.visible } else 0
                    val dimmed = searching && matches == 0
                    val label = entry.uiName
                    navRow(draw, row, entry.icon, label, active, if (matches > 0) "$matches" else "", box.x + COLLAPSED_SIDEBAR / 2, collapse, dimmed)
                    if (collapse > .5f && draw.hovered(row)) tooltip = label
                    sideButtons += Button(row) { openCategory(entry) }
                }
                y += rowStep
            }
        }
        sideScroll.draw(draw)
    }


    private fun navRow(
        draw: UiDraw, row: UiRect, icon: UiIcon, label: String, active: Boolean, trailing: String, centerX: Float, collapse: Float, dimmed: Boolean,
    ) {
        val hovered = draw.hovered(row)
        if (active) draw.fill(row, UiTheme.accent(ACTIVE_TINT), UiTheme.cardRadius) else draw.rowHover(row, radius = UiTheme.cardRadius)
        val alpha = if (dimmed && !hovered) .4f else 1f
        val baseColor = if (active || hovered) UiTheme.text else UiTheme.secondary
        val color = ColorUtil.scaleAlpha(baseColor, alpha)
        val iconX = row.x + NAV_ICON_X
        draw.icon(icon, iconX + (centerX - iconX) * collapse, row.cy, if (active) UiTheme.accent else color)
        if (collapse >= 1f) return
        val textX = row.x + NAV_TEXT_X
        val fade = (1f - collapse) * alpha
        draw.clipped(row) {
            val trailingX = if (trailing.isEmpty()) row.right - 10
                else draw.textRight(trailing, row.right - 12, row.cy + .5f, ColorUtil.scaleAlpha(UiTheme.muted, fade), UiTheme.smallSize, mono = true)
            val maxWidth = if (collapse > 0f) Float.POSITIVE_INFINITY else trailingX - textX - 6
            draw.text(label, textX, row.cy, ColorUtil.scaleAlpha(baseColor, fade), maxWidth = maxWidth, strong = active)
        }
    }

    private fun layoutCards(width: Float): CardLayout {
        val columns = MenuCards.columns(width)
        val cardWidth = MenuCards.columnWidth(width, columns)
        if (!searching) {
            var top = 0f
            val placed = listed.chunked(columns).flatMap { row ->
                val height = MenuCards.CARD_HEIGHT
                val items = row.mapIndexed { column, result ->
                    Card(result, UiRect(column * (cardWidth + MenuCards.CARD_GAP), top, cardWidth, height))
                }
                top += height + MenuCards.CARD_GAP
                items
            }
            val height = placed.lastOrNull()?.let { it.box.bottom + MenuCards.CARD_GAP + 6 } ?: 0f
            return CardLayout(emptyList(), placed, height)
        }
        val sections = mutableListOf<SearchSection>()
        val placed = mutableListOf<Card>()
        var top = 0f
        val grouped = listed.groupBy { it.feature.category }
        for ((cat, group) in grouped) {
            val collapsed = cat in collapsedSearchCategories
            val header = UiRect(0f, top, width, SEARCH_SECTION_HEIGHT)
            sections += SearchSection(cat, header, group, collapsed)
            top += SEARCH_SECTION_HEIGHT + if (collapsed) SEARCH_COLLAPSED_GAP else SEARCH_HEADER_GAP
            if (!collapsed) {
                for (row in group.chunked(columns)) {
                    for ((column, result) in row.withIndex()) {
                        placed += Card(result, UiRect(column * (cardWidth + MenuCards.CARD_GAP), top, cardWidth, MenuCards.CARD_HEIGHT))
                    }
                    top += MenuCards.CARD_HEIGHT + MenuCards.CARD_GAP
                }
                top += SEARCH_SECTION_GAP - MenuCards.CARD_GAP
            }
        }
        val height = if (sections.isEmpty()) 0f else (top + 6f).coerceAtLeast(0f)
        return CardLayout(sections, placed, height)
    }

    private fun drawResults(draw: UiDraw, box: UiRect, seconds: Float) {
        contentButtons.clear()
        val layout = configListLayout(box)
        val left = layout.cards.x
        val right = layout.cards.right
        contentViewport = layout.viewport
        val cardLayout = layoutCards(right - left)
        cards = cardLayout.cards
        val scrollOffset = contentScroll.layout(contentViewport, cardLayout.contentHeight, seconds, trackInset = UiTheme.frameRadius)
        if (revealSelected) {
            revealSelected = false
            val target = selected
            if (target != null) {
                cards.firstOrNull { it.result.feature === target }?.let {
                    contentScroll.reveal(it.box.y, it.box.bottom + MenuCards.CARD_GAP + 8)
                }
            }
        }
        val top = contentViewport.y + 2 - scrollOffset
        draw.clipped(contentViewport) {
            if (listed.isEmpty()) {
                val message = if (searching) "no matches for \"${search.value.trim()}\"" else "no features in this category"
                draw.centered(message, contentViewport.copy(y = contentViewport.cy - 18f, h = 18f), UiTheme.secondary)
                if (searching) {
                    draw.centered("try a module, setting, or category name", contentViewport.copy(y = contentViewport.cy + 2f, h = 16f), UiTheme.muted, UiTheme.smallSize)
                }
            }
            for (section in cardLayout.sections) {
                val header = section.header.copy(x = left + section.header.x, y = top + section.header.y)
                if (!contentViewport.intersects(header)) continue
                val hovered = draw.hovered(header)
                if (hovered) draw.fill(header, if (draw.pressed) UiTheme.pressed else UiTheme.hover, UiTheme.controlRadius)
                draw.chevron(header.x + 9f, header.cy, if (section.collapsed) Direction.RIGHT else Direction.DOWN, if (hovered) UiTheme.text else UiTheme.muted)
                draw.icon(section.category.icon, header.x + 25f, header.cy, if (hovered) UiTheme.text else UiTheme.secondary)
                val label = section.category.uiName
                val labelX = header.x + 39f
                val count = "${section.results.size}"
                val countWidth = SkijaFonts.measureWidth(count, UiTheme.smallSize, mono = true)
                val maxLabelWidth = (header.right - labelX - countWidth - 20f).coerceAtLeast(0f)
                draw.text(label, labelX, header.cy, if (hovered) UiTheme.text else UiTheme.secondary, maxWidth = maxLabelWidth, strong = true)
                val labelWidth = minOf(SkijaFonts.measureWidth(label, UiTheme.bodySize, strong = true), maxLabelWidth)
                val countX = labelX + labelWidth + 8f
                draw.text(count, countX, header.cy + .5f, UiTheme.muted, UiTheme.smallSize, mono = true)
                val ruleStart = countX + countWidth + 10f
                if (ruleStart < header.right - 8f) draw.divider(ruleStart, header.right - 4f, header.cy)
                contentButtons += Button(header) { toggleSearchCategory(section.category) }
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
                val textWidth = (textRight - inner - 6).coerceAtLeast(0f)
                MenuCards.surface(draw, card, interactive = !overToggle)
                if (split && feature === shown) draw.fill(card, UiTheme.accent(ACTIVE_TINT), UiTheme.cardRadius)
                if (!split && cursor == index) draw.border(card, UiTheme.accent, UiTheme.cardRadius)
                val name = feature.name
                val enabledAmount = if (feature.toggleable) enabledAmount(feature, seconds) else 1f
                val nameColor = UiTheme.blend(UiTheme.secondary, UiTheme.text, enabledAmount)
                val matchingSettings = if (searching) placed.result.summary else ""
                val description = feature.description.lowercase().trimEnd('.')
                if (searching && matchingSettings.isNotEmpty()) {
                    draw.text(name, inner, card.y + MenuCards.CARD_TITLE_Y, nameColor, maxWidth = textWidth, strong = true)
                    draw.text(matchingSettings, inner, card.y + MenuCards.CARD_SUBTITLE_Y, UiTheme.secondary, UiTheme.smallSize, textWidth)
                } else {
                    MenuCards.text(draw, card, name, description, nameColor, textRight)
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

    private fun guiUnit(): Float = minecraft.window.guiScale.coerceAtLeast(1) * uiWidth / minecraft.window.width

    private fun drawFeaturePane(
        draw: UiDraw, feature: Feature, matches: List<SettingEntry>, pane: UiRect, screen: UiRect, seconds: Float,
    ) {
        val previewMinWidth = when {
            feature === InventoryHud -> INVENTORY_PREVIEW_MIN_WIDTH
            feature === Viewmodel && hasLivePlayer() -> VIEWMODEL_PREVIEW_MIN_WIDTH
            else -> Float.POSITIVE_INFINITY
        }
        val body = if (pane.h >= PREVIEW_MIN_PANE && pane.w >= previewMinWidth) {
            val previewH = if (feature === Viewmodel) minOf(VIEWMODEL_PREVIEW_HEIGHT, pane.h * 0.46f) else minOf(INVENTORY_PREVIEW_HEIGHT, pane.h * 0.34f)
            val well = UiRect(pane.x + FeaturePane.PADDING, pane.y + 10f, (pane.w - FeaturePane.PADDING * 2f).coerceAtLeast(0f), previewH)
            previewBox = if (feature === Viewmodel) {
                draw.withHoverSuppressed(featurePane.hasActivePopup) { ViewmodelPreview.drawWell(draw, well, guiUnit()) }
            } else {
                draw.outlined(well, UiTheme.frame, UiTheme.outline, UiTheme.cardRadius)
                well
            }
            UiRect(pane.x, well.bottom + 4f, pane.w, (pane.bottom - well.bottom - 4f).coerceAtLeast(0f))
        } else pane
        featurePane.draw(draw, feature, matches, body, screen, seconds, drawOverlay = false)
        featurePane.overlay(draw)
    }

    private fun drawSearchModal(
        draw: UiDraw, feature: Feature, matches: List<SettingEntry>, frame: UiRect, screen: UiRect, seconds: Float,
    ) {
        val modalWidth = minOf(MODAL_WIDTH, frame.w - 48f).coerceAtLeast(240f)
        val modalHeight = minOf(MODAL_HEIGHT, frame.h - 48f).coerceAtLeast(200f)
        modalBox = UiRect(frame.cx - modalWidth / 2f, frame.cy - modalHeight / 2f, modalWidth, modalHeight)
        modalCloseBox = UiRect(modalBox.right - FeaturePane.PADDING - 22f, modalBox.y + (MODAL_HEADER - 28f) / 2f, 28f, 28f)
        draw.fill(frame, UiTheme.scrim, UiTheme.frameRadius)
        draw.shadow(modalBox, UiTheme.frameRadius)
        draw.outlined(modalBox, UiTheme.panel, UiTheme.outline, UiTheme.frameRadius)
        val titleX = modalBox.x + FeaturePane.PADDING
        draw.withHoverSuppressed(featurePane.hasActivePopup) {
            draw.icon(feature.category.icon, titleX + 8f, modalBox.y + MODAL_HEADER / 2f, UiTheme.secondary)
            drawFeatureTitle(draw, feature, titleX + 24f, modalBox.y + MODAL_HEADER / 2f, modalCloseBox.x - titleX - 32f, UiTheme.modalTitleSize, seconds)
            draw.close(modalCloseBox)
        }
        draw.divider(modalBox.x + 1f, modalBox.right - 1f, modalBox.y + MODAL_HEADER)
        val pane = UiRect(modalBox.x, modalBox.y + MODAL_HEADER, modalBox.w, (modalBox.h - MODAL_HEADER).coerceAtLeast(0f))
        drawFeaturePane(draw, feature, matches, pane, screen, seconds)
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean =
        featurePane.captureMouse(event.buttonInfo()) || click(toUi(event.x()), toUi(event.y()), event.button())

    internal fun click(x: Float, y: Float, button: Int): Boolean {
        if (searchModalOpen) {
            if (modalBox.w == 0f) return true
            if (featurePane.clickPopup(x, y, button)) return true
            if (!modalBox.contains(x, y) || (button == InputConstants.MOUSE_BUTTON_LEFT && modalCloseBox.contains(x, y))) {
                returnToList()
            } else if (button == InputConstants.MOUSE_BUTTON_LEFT && !clickPane(x, y) && paneToggle.contains(x, y)) {
                shown?.let(::toggleFeature)
            }
            return true
        }
        if (shown != null && featurePane.clickPopup(x, y, button)) return true
        if (button != InputConstants.MOUSE_BUTTON_LEFT) return false
        if (search.value.isNotEmpty() && searchClearBox.contains(x, y)) {
            search.replace("")
            search.active = false
            searchChanged()
            return true
        }
        if (searchBox.contains(x, y)) {
            featurePane.finish()
            search.focus(x, UiTextInput.content(searchFieldBox))
            search.active = true
            return true
        }
        search.active = false
        if (brandBox.contains(x, y)) {
            sidebarCollapsed = !sidebarCollapsed
            return true
        }
        if (shown != null && clickPane(x, y)) {
            return true
        }
        when {
            shown != null && backBox.contains(x, y) -> returnToList()
            paneToggle.contains(x, y) -> shown?.let(::toggleFeature)
            hudButton.contains(x, y) -> minecraft.gui.setScreen(GsmHudEditorScreen(this))
            settingsButton.contains(x, y) -> openCategory(Category.SETTINGS, GsmSettings)
            sideScroll.click(x, y) -> Unit
            sideViewport.contains(x, y) -> return activateAt(sideButtons, x, y)
            listVisible && resultsQuery == search.value && contentScroll.click(x, y) -> Unit
            listVisible && resultsQuery == search.value && contentViewport.contains(x, y) -> return activateAt(contentButtons, x, y)
            else -> return false
        }
        return true
    }

    private fun clickPane(x: Float, y: Float): Boolean =
        featurePane.click(x, y) || (shown === Viewmodel && previewBox.w > 0f && ViewmodelPreview.click(x, y))

    private fun activateAt(buttons: List<Button>, x: Float, y: Float): Boolean {
        val button = buttons.firstOrNull { it.bounds.contains(x, y) } ?: return false
        button.activate()
        return true
    }

    override fun mouseScrolled(x: Double, y: Double, scrollX: Double, scrollY: Double): Boolean {
        val px = toUi(x)
        val py = toUi(y)
        if (searchModalOpen) return featurePane.wheel(px, py, scrollY)
        return (shown != null && featurePane.wheel(px, py, scrollY)) || sideScroll.wheel(px, py, scrollY) ||
            (listVisible && resultsQuery == search.value && contentScroll.wheel(px, py, scrollY))
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val y = toUi(event.y())
        if (searchModalOpen) return featurePane.drag(toUi(event.x()), y)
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
        if (searchModalOpen) {
            if (featurePane.key(event)) return true
            if (event.isEscape) {
                returnToList()
                return true
            }
            return true
        }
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
        val navigable = if (split) listed else cards.map(Card::result)
        if (step != 0 && navigable.isNotEmpty()) {
            val current = if (split) navigable.indexOfFirst { it.feature === shown }.takeIf { it >= 0 } else cursor
            val next = nextCursor(current, step, navigable.size)
            if (split) selectFeature(navigable[next].feature) else cursor = next
            cards.getOrNull(next)?.let { contentScroll.reveal(it.box.y, it.box.bottom + MenuCards.CARD_GAP + 8) }
            return true
        }
        if (!event.isConfirmation) return false
        val target = cursor?.let(navigable::getOrNull) ?: navigable.singleOrNull()?.takeIf { searching } ?: return false
        activate(target.feature)
        return true
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (searchModalOpen) return featurePane.type(event)
        if (shown != null && featurePane.type(event)) return true
        if (!search.active && event.isAllowedChatCharacter && event.codepointAsString().isNotBlank()) search.active = true
        if (!search.type(event)) return false
        searchChanged()
        return true
    }

    override fun removed() {
        if (!searching) {
            val current = selected ?: shown
            if (current != null) {
                lastCategory = current.category
                lastFeature = current
            }
        }
        search.active = false
        featurePane.finish()
        sideScroll.release()
        contentScroll.release()
        saveConfig()
        super.removed()
    }

    private fun toggleSearchCategory(category: Category) {
        if (!collapsedSearchCategories.add(category)) collapsedSearchCategories.remove(category)
        cursor = null
    }

    private fun searchChanged() {
        if (!searching) collapsedSearchCategories.clear()
        selectCategory(category)
    }

    private fun openCategory(next: Category, focus: Feature? = null) {
        if (search.value.isNotEmpty()) {
            search.replace("")
        }
        collapsedSearchCategories.clear()
        selectCategory(next, focus)
    }

    private fun selectCategory(next: Category, focus: Feature? = null) {
        displayedFeature.show(null)
        category = next
        lastCategory = next
        selected = focus
        if (!searching) lastFeature = focus
        revealSelected = focus != null
        cursor = null
        listed = emptyList()
        contentButtons.clear()
        contentScroll.reset()
        if (focus != null) featurePane.resetScroll()
    }

    private fun returnToList() {
        displayedFeature.show(null)
        selected = null
        if (!searching) lastFeature = null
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
        if (!searching) category = feature.category
        lastCategory = feature.category
        lastFeature = feature
        selected = feature
        featurePane.resetScroll()
    }

    private companion object {
        const val SEARCH_WIDTH = 260f
        const val HEADER_CONTROL = 32f
        const val HEADER_GAP = 6f
        const val SEARCH_ANIMATION_RATE = 16f
        const val SEARCH_ICON_X = 13f
        const val SEARCH_TEXT_INSET = 18f
        const val SEARCH_TEXT_DELAY = .3f
        const val SEARCH_PLACEHOLDER = "Search"
        const val SEARCH_SECTION_HEIGHT = 26f
        const val SEARCH_HEADER_GAP = 6f
        const val SEARCH_COLLAPSED_GAP = 4f
        const val SEARCH_SECTION_GAP = 14f
        const val MODAL_WIDTH = 580f
        const val MODAL_HEIGHT = 500f
        const val MODAL_HEADER = 50f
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
        const val INVENTORY_PREVIEW_HEIGHT = 136f
        const val VIEWMODEL_PREVIEW_HEIGHT = 260f
        const val PREVIEW_MIN_PANE = 220f
        const val INVENTORY_PREVIEW_MIN_WIDTH = 140f
        const val VIEWMODEL_PREVIEW_MIN_WIDTH = 340f
    }
}

private var lastCategory = Category.GENERAL
private var lastFeature: Feature? = null
private var sidebarCollapsed = true

private const val LIST_CARD_WIDTH = 350f
private const val SIDE_INSET = 8f
private const val MIN_SIDE_ROW_STEP = 34f
private const val MAX_SIDE_ROW_STEP = 46f

internal val configSidebarCategories = Category.entries.filter { it != Category.SETTINGS }

internal data class ConfigSidebarLayout(val viewport: UiRect, val rowStep: Float, val contentHeight: Float)

internal fun configSidebarLayout(box: UiRect): ConfigSidebarLayout {
    val available = (box.h - MenuCards.HEADER_HEIGHT - SIDE_INSET).coerceAtLeast(0f)
    val categoryCount = configSidebarCategories.size
    val maxStep = (available / 3).coerceIn(24f, MAX_SIDE_ROW_STEP)
    val minStep = minOf(MIN_SIDE_ROW_STEP, maxStep)
    val step = floor((available - 8) / categoryCount).coerceIn(minStep, maxStep)
    val viewport = UiRect(box.x, box.y + MenuCards.HEADER_HEIGHT, box.w, available)
    return ConfigSidebarLayout(viewport, step, categoryCount * step + 8)
}

internal const val LIST_WITH_SETTINGS_MIN_WIDTH = 690f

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
