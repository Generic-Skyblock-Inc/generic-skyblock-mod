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
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import kotlin.math.floor

class GsmConfigScreen(parent: Screen? = null, focus: Feature? = null) : GsmSkijaScreen("Generic SkyBlock Mod", parent) {
    private data class SearchResult(val feature: Feature, val settings: List<SettingEntry>, val summary: String)
    private data class Button(val bounds: UiRect, val activate: () -> Unit)
    private data class Card(val result: SearchResult, val box: UiRect)

    private val search = UiTextInput()
    private val sideScroll = UiScroll()
    private val contentScroll = UiScroll()
    private val featurePane = FeaturePane(::applyUiMode) { minecraft.gui.setScreen(GsmHudEditorScreen(this, it)) }
    private val sideButtons = mutableListOf<Button>()
    private val contentButtons = mutableListOf<Button>()
    private val toggleAnimations = mutableMapOf<Feature, Float>()
    private var resultsQuery: String? = null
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
    private var closeBox = searchBox
    private var backBox = searchBox
    private var sideViewport = searchBox
    private var contentViewport = searchBox
    private var hudButton = searchBox
    private var settingsButton = searchBox
    private val searching get() = search.value.isNotBlank()
    private val listVisible get() = split || shown == null

    internal override fun draw(draw: UiDraw, seconds: Float) {
        draw(draw, seconds, UiRect(0f, 0f, uiWidth, uiHeight), GsmMod.features.features, GsmMod.config.lastSaveError)
    }

    internal fun draw(draw: UiDraw, seconds: Float, screen: UiRect, features: List<Feature>, saveError: String?) {
        val frameWidth = minOf(920f, maxOf(screen.w * .9f, minOf(306f, screen.w - 12)))
        val frameHeight = minOf(540f, maxOf(screen.h * .86f, minOf(196f, screen.h - 12)))
        val frame = UiRect((screen.w - frameWidth) / 2, (screen.h - frameHeight) / 2, frameWidth, frameHeight)
        val sidebarWidth = (frame.w * .22f).coerceIn(minOf(112f, frame.w * .37f), 196f)
        val sidebar = UiRect(frame.x, frame.y, sidebarWidth, frame.h)
        val main = UiRect(sidebar.right, frame.y, frame.w - sidebarWidth, frame.h)
        val header = main.copy(h = HEADER_HEIGHT)
        val content = UiRect(main.x, header.bottom, main.w, (main.h - HEADER_HEIGHT).coerceAtLeast(0f))
        draw.shadow(frame, UiTheme.frameRadius)
        draw.fill(frame, UiTheme.panel, UiTheme.frameRadius)
        draw.clipped(frame, UiTheme.frameRadius) { draw.fill(sidebar, UiTheme.frame) }
        draw.rule(sidebar.right, frame.y, frame.bottom)
        draw.border(frame, UiTheme.outline, UiTheme.frameRadius)

        updateSearchResults(features)
        val categoryResults = resultsByCategory[category].orEmpty()
        listed = if (searching) results else categoryResults
        split = showsListWithSettings(content.w, searching, listed.size)
        val feature = shownFeature(split, selected, listed.map { it.feature })
        displayedFeature.show(feature)
        val settings = listed.firstOrNull { it.feature === feature }?.settings.orEmpty()
        val splitLayout = if (split) configSplitLayout(content) else null

        draw.withHoverSuppressed(featurePane.hasActivePopup) {
            searchBox = UiRect(sidebar.x + SIDE_PADDING, frame.y + (HEADER_HEIGHT - 32) / 2, sidebar.w - SIDE_PADDING * 2, 32f)
            search.draw(draw, searchBox, "Search", icon = true)
            closeBox = UiRect(main.right - FeaturePane.PADDING - 22, header.cy - 14, 28f, 28f)
            draw.close(closeBox)
            drawLocation(draw, header)
            saveError?.let { message ->
                val x = header.x + FeaturePane.PADDING
                draw.text(message, x, header.bottom - 7, UiTheme.error, UiTheme.smallSize, closeBox.x - x)
            }
            drawSidebar(draw, sidebar, seconds)
            if (splitLayout != null && feature != null) {
                drawResults(draw, splitLayout.list, seconds)
            } else if (feature == null) {
                drawResults(draw, content, seconds)
            }
        }
        if (feature != null) {
            val pane = splitLayout?.pane ?: content
            featurePane.draw(draw, feature, settings, pane, screen, seconds, drawOverlay = false)
            featurePane.overlay(draw)
        }
    }

    private fun drawLocation(draw: UiDraw, header: UiRect) {
        val feature = shown.takeUnless { split }
        val left = header.x + FeaturePane.PADDING
        val textRight = closeBox.x - 10
        if (feature == null) {
            backBox = UiRect(0f, 0f, 0f, 0f)
            val label = if (searching) "Search" else category.uiName
            draw.title(label, left, header.cy, textRight - left)
            val toggleable = listed.filter { it.feature.toggleable }
            val summary = when {
                searching -> if (listed.size == 1) "1 result" else "${listed.size} results"
                toggleable.isEmpty() -> ""
                else -> "${toggleable.count { it.feature.enabled }} of ${toggleable.size} on"
            }
            val summaryX = left + SkijaFonts.measureWidth(label, UiTheme.titleSize, strong = true) + 12
            draw.text(summary, summaryX, header.cy + 2.5f, UiTheme.muted, UiTheme.smallSize, textRight - summaryX)
            return
        }
        val crumb = feature.category.uiName
        val crumbWidth = SkijaFonts.measureWidth(crumb, UiTheme.bodySize)
        backBox = UiRect(left - 6, header.cy - 14, crumbWidth + 36, 28f)
        val hovered = draw.hovered(backBox)
        if (hovered) draw.fill(backBox, if (draw.pressed) UiTheme.pressed else UiTheme.selected, UiTheme.controlRadius)
        draw.chevron(backBox.x + 12, backBox.cy, Direction.LEFT, if (hovered) UiTheme.text else UiTheme.secondary)
        draw.text(crumb, backBox.x + 24, header.cy + .5f, if (hovered) UiTheme.text else UiTheme.secondary)
        val nameX = backBox.right + 10
        draw.rule(backBox.right + 2, header.cy - 8, header.cy + 8, UiTheme.outline)
        draw.title(feature.name, nameX, header.cy, textRight - nameX)
    }

    private fun updateSearchResults(features: List<Feature>) {
        val query = search.value
        if (resultsQuery == query) return
        results = UiSearchFilter.features(features, query).map { feature ->
            SearchResult(feature, UiSearchFilter.settings(feature, query),
                UiSearchFilter.matchedSettings(feature, query).joinToString(", ") { it.name })
        }
        resultsByCategory = results.groupBy { it.feature.category }
        resultsQuery = query
    }

    private fun drawSidebar(draw: UiDraw, box: UiRect, seconds: Float) {
        sideButtons.clear()
        val layout = configSidebarLayout(box)
        val rowStep = layout.rowStep
        val onSettings = selected === GsmSettings
        sideViewport = layout.viewport
        var y = sideViewport.y + 4 - sideScroll.layout(sideViewport, layout.contentHeight, seconds, trackInset = UiTheme.frameRadius)
        draw.clipped(sideViewport) {
            for (entry in Category.entries) {
                val row = sideRow(box, y, rowStep)
                if (sideViewport.intersects(row)) {
                    val active = entry == category && !searching && !onSettings
                    val matches = if (searching) resultsByCategory[entry].orEmpty().size else 0
                    navRow(draw, row, entry.icon, entry.uiName, active, if (matches > 0) "$matches" else "")
                    sideButtons += Button(row) { openCategory(entry) }
                }
                y += rowStep
            }
        }
        sideScroll.draw(draw)
        val footer = sideViewport.bottom
        draw.divider(box.x + SIDE_PADDING, box.right - SIDE_PADDING, footer + 4)
        hudButton = sideRow(box, footer + 9, rowStep)
        settingsButton = sideRow(box, footer + 9 + rowStep, rowStep)
        navRow(draw, hudButton, UiIcon.HUD, "HUD Editor", active = false, trailing = "")
        navRow(draw, settingsButton, UiIcon.SETTINGS, "Settings", active = onSettings, trailing = "")
    }

    private fun sideRow(sidebar: UiRect, y: Float, step: Float) = configSidebarRow(sidebar, y, step)

    private fun navRow(draw: UiDraw, row: UiRect, icon: UiIcon, label: String, active: Boolean, trailing: String) {
        val hovered = draw.hovered(row)
        if (active) draw.fill(row, UiTheme.accent(ACTIVE_TINT), UiTheme.cardRadius) else draw.rowHover(row, radius = UiTheme.cardRadius)
        val color = if (active || hovered) UiTheme.text else UiTheme.secondary
        val narrow = row.w < 112
        val textX = row.x + if (narrow) 28 else 38
        draw.icon(icon, row.x + if (narrow) 14 else 20, row.cy, if (active) UiTheme.accent else color)
        val trailingX = if (trailing.isEmpty()) row.right - 10
            else draw.textRight(trailing, row.right - 12, row.cy + .5f, UiTheme.muted, UiTheme.smallSize, mono = true)
        draw.text(label, textX, row.cy, color, maxWidth = trailingX - textX - 6, strong = active)
    }

    private fun layoutCards(width: Float): List<Card> {
        val columns = if (width >= TWO_COLUMN_WIDTH) 2 else 1
        val cardWidth = (width - CARD_GAP * (columns - 1)) / columns
        var top = 0f
        return listed.chunked(columns).flatMap { row ->
            val height = if (row.all { it.summary.isEmpty() }) CARD_HEIGHT else CARD_HEIGHT + 17
            val placed = row.mapIndexed { column, result ->
                Card(result, UiRect(column * (cardWidth + CARD_GAP), top, cardWidth, height))
            }
            top += height + CARD_GAP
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
        val contentHeight = (cards.lastOrNull()?.box?.bottom ?: 0f) + CARD_GAP + 6
        val top = contentViewport.y + 2 - contentScroll.layout(contentViewport, contentHeight, seconds, trackInset = UiTheme.frameRadius)
        draw.clipped(contentViewport) {
            if (listed.isEmpty()) {
                val message = if (searching) "Nothing matches \"${search.value.trim()}\"" else "No features in this category"
                draw.text(message, left, top + 18, UiTheme.secondary, maxWidth = right - left)
                if (searching) {
                    draw.text("Search looks at feature and setting names.", left, top + 36, UiTheme.muted, UiTheme.smallSize, right - left)
                }
            }
            for ((index, placed) in cards.withIndex()) {
                val (feature, _, matchingSettings) = placed.result
                val card = placed.box.copy(x = left + placed.box.x, y = top + placed.box.y)
                if (!contentViewport.intersects(card)) continue
                val inner = card.x + CARD_PADDING
                val innerRight = card.right - CARD_PADDING
                val hasSettings = feature.settings.isNotEmpty()
                val chevronColumn = if (split) 0f else CHEVRON_COLUMN
                val toggleHit = UiRect(innerRight - chevronColumn - UiTheme.toggleWidth - 10, card.y, UiTheme.toggleWidth + 20, card.h)
                val overToggle = feature.toggleable && draw.hovered(toggleHit)
                val over = draw.hovered(card) && !overToggle
                val textRight = if (feature.toggleable) toggleHit.x else innerRight - chevronColumn
                val textWidth = textRight - inner - 6
                draw.card(card, if (over && draw.pressed) UiTheme.pressed else if (over) UiTheme.hover else UiTheme.raised)
                if (split && feature === shown) draw.fill(card, UiTheme.accent(ACTIVE_TINT), UiTheme.cardRadius)
                if (!split && cursor == index) draw.border(card, UiTheme.accent, UiTheme.cardRadius)
                val nameWidth = SkijaFonts.measureWidth(feature.name, UiTheme.bodySize, strong = true)
                val nameColor = if (feature.enabled || !feature.toggleable) UiTheme.text else UiTheme.secondary
                draw.text(feature.name, inner, card.y + 22, nameColor, maxWidth = textWidth, strong = true)
                if (searching) {
                    draw.text(feature.category.uiName, inner + nameWidth + 10, card.y + 22.5f, UiTheme.muted, UiTheme.smallSize,
                        textWidth - nameWidth - 10)
                }
                draw.text(feature.description, inner, card.y + 40, UiTheme.muted, UiTheme.smallSize, textWidth)
                if (matchingSettings.isNotEmpty()) {
                    draw.text(matchingSettings, inner, card.y + 57, UiTheme.secondary, UiTheme.smallSize, textWidth)
                }
                if (hasSettings && !split) draw.chevron(innerRight - 4, card.cy, Direction.RIGHT, if (over) UiTheme.text else UiTheme.muted)
                if (feature.toggleable) {
                    val target = if (feature.enabled) 1f else 0f
                    val position = UiAnim.approach(toggleAnimations[feature] ?: target, target, seconds)
                    toggleAnimations[feature] = position
                    draw.toggle(UiRect(toggleHit.x + 10, toggleHit.cy - UiTheme.toggleHeight / 2,
                        UiTheme.toggleWidth, UiTheme.toggleHeight), position)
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
            return true
        }
        if (shown != null && !split) search.active = false
        if (shown != null && featurePane.click(x, y)) {
            search.active = false
            return true
        }
        when {
            closeBox.contains(x, y) -> onClose()
            backBox.contains(x, y) -> selectCategory(category)
            hudButton.contains(x, y) -> minecraft.gui.setScreen(GsmHudEditorScreen(this))
            settingsButton.contains(x, y) -> openCategory(GsmSettings.category, GsmSettings)
            sideScroll.click(x, y) -> Unit
            sideViewport.contains(x, y) -> return activateAt(sideButtons, x, y)
            listVisible && contentScroll.click(x, y) -> Unit
            listVisible && contentViewport.contains(x, y) -> return activateAt(contentButtons, x, y)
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
            (listVisible && contentScroll.wheel(px, py, scrollY))
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val y = toUi(event.y())
        return (shown != null && featurePane.drag(toUi(event.x()), y)) || sideScroll.drag(y) || contentScroll.drag(y)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean =
        event.button() == InputConstants.MOUSE_BUTTON_LEFT && (featurePane.release() || sideScroll.release() || contentScroll.release())

    override fun keyPressed(event: KeyEvent): Boolean {
        if (shown != null && featurePane.key(event)) return true
        if (listVisible && moveCursor(event)) return true
        if (search.active) {
            if (event.isEscape && search.value.isEmpty()) {
                search.active = false
                return super.keyPressed(event)
            }
            if (event.isEscape) {
                search.replace("")
                searchChanged()
                return true
            }
            val before = search.value
            if (search.key(event)) {
                if (before != search.value) searchChanged()
                return true
            }
        }
        if (event.isEscape && selected != null && !split) {
            selectCategory(category)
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
            cards.getOrNull(next)?.let { contentScroll.reveal(it.box.y, it.box.bottom + CARD_GAP + 8) }
            return true
        }
        if (!event.isConfirmation) return false
        val target = cursor?.let(listed::getOrNull) ?: listed.singleOrNull()?.takeIf { searching } ?: return false
        activate(target.feature)
        return true
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (shown != null && featurePane.type(event)) return true
        if (!search.type(event)) return false
        searchChanged()
        return true
    }

    override fun init() {
        super.init()
        if (selected == null) search.active = true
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
        sideScroll.reset()
    }

    private fun openCategory(next: Category, focus: Feature? = null) {
        if (search.value.isNotEmpty()) {
            search.replace("")
            search.active = false
            sideScroll.reset()
        }
        selectCategory(next, focus)
    }

    private fun selectCategory(next: Category, focus: Feature? = null) {
        featurePane.finish()
        category = next
        lastCategory = next
        search.active = focus == null
        selected = focus
        cursor = null
        contentScroll.reset()
        if (focus != null) featurePane.resetScroll()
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
        featurePane.finish()
        category = feature.category
        selected = feature
        featurePane.resetScroll()
    }

    private companion object {
        const val SIDE_PADDING = 12f
        const val ACTIVE_TINT = 0x26
        const val CARD_HEIGHT = 62f
        const val CARD_GAP = 8f
        const val CARD_PADDING = 14f
        const val TWO_COLUMN_WIDTH = 520f
        const val CHEVRON_COLUMN = 18f
    }
}

private var lastCategory = Category.GENERAL

private const val LIST_CARD_WIDTH = 300f
private const val SIDE_INSET = 8f
private const val HEADER_HEIGHT = 56f
private const val FOOTER_PADDING = 17f
private const val MIN_SIDE_ROW_STEP = 34f
private const val MAX_SIDE_ROW_STEP = 46f

internal data class ConfigSidebarLayout(val viewport: UiRect, val rowStep: Float, val contentHeight: Float)

internal fun configSidebarLayout(box: UiRect): ConfigSidebarLayout {
    val available = (box.h - HEADER_HEIGHT - FOOTER_PADDING).coerceAtLeast(0f)
    val categoryCount = Category.entries.size
    val maxStep = (available / 3).coerceIn(24f, MAX_SIDE_ROW_STEP)
    val minStep = minOf(MIN_SIDE_ROW_STEP, maxStep)
    val step = floor((available - 8) / (categoryCount + 2)).coerceIn(minStep, maxStep)
    val viewport = UiRect(box.x, box.y + HEADER_HEIGHT, box.w, (available - 2 * step).coerceAtLeast(0f))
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

internal fun configSidebarRow(sidebar: UiRect, y: Float, step: Float): UiRect =
    UiRect(sidebar.x + SIDE_INSET, y + 2, (sidebar.w - SIDE_INSET - maxOf(SIDE_INSET, UiScroll.CONTENT_GUTTER)).coerceAtLeast(0f), (step - 4).coerceAtLeast(0f))

internal class DisplayedFeatureState<T>(private val finish: () -> Unit) {
    var current: T? = null
        private set

    fun show(feature: T?) {
        if (current === feature) return
        finish()
        current = feature
    }
}
