package dev.gsm.features.economy

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.features.inventory.ContainerSearch
import dev.gsm.features.inventory.itemlist.ItemList
import dev.gsm.mixin.AbstractSignEditScreenAccess
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.OverlayButton
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException
import java.time.Duration
import kotlin.math.floor
import kotlin.math.sign
import kotlin.math.roundToInt

@GsmFeature
internal object SearchOverlay : Feature(
    "search_overlay", "AH and Bazaar Search", "item search with suggestions for auction house and bazaar search signs", Category.ECONOMY,
) {
    private const val HISTORY_CAPACITY = 10
    private const val PANEL_WIDTH = 260
    private const val ROW_HEIGHT = 18
    private const val HINT_HEIGHT = 13
    private const val ICON_SPACE = 20
    private const val INPUT_HEIGHT = 18
    private const val PADDING = 8
    private const val SEARCH_LABEL = "Search"
    private val priceWait = Duration.ofMinutes(1).toNanos()
    private val signHandoff = Duration.ofSeconds(12).toNanos()

    private val inAuctionHouse = toggle("auction_house", "Auction House Search", true)
    private val inBazaar = toggle("bazaar", "Bazaar Search", true)
    private val maxSuggestions = slider("suggestions", "Suggestions", 8.0, 1.0..15.0, visibleWhen = { inAuctionHouse.value || inBazaar.value })
    private val lookupKey = keybind("market_lookup_key", "Search Hovered Item Key").describedAs("opens the bazaar or auction search for it")

    private enum class RowKind { SUGGESTION, RECENT }

    private data class Row(val text: String, val kind: RowKind)

    private data class PlacedRow(val row: Row, val index: Int, val y: Int)

    private class ClosedContainer(val title: String, val closedAt: Long)

    private class Session(val screen: AbstractSignEditScreen, val location: SearchLocation, val sign: SearchSign) {
        val editor = SearchQueryEditor(sign.currentQuery, SearchOverlayLogic.maxQueryLength(sign.inputLines),
            { Minecraft.getInstance().keyboardHandler.clipboard }, { Minecraft.getInstance().keyboardHandler.clipboard = it })
        val query get() = editor.value
        val submission get() = rows.getOrNull(selected)?.text ?: query
        var offset = 0
        val openedAt = System.nanoTime()
        var version = -1L
        var repoVersion: String? = null
        var selected = -1
        var rows: List<Row> = emptyList()
        var drawnRows: List<PlacedRow> = emptyList()
    }

    private class PanelBounds(val x: Int, val y: Int, val width: Int, val inputY: Int, val searchX: Int, val rowsY: Int)

    private class NameCache(val location: SearchLocation, val version: Long, val repoVersion: String?, val ids: Map<String, String>) {
        val names = ids.keys.sorted()
        val idsByLowercaseName = ids.mapKeys { it.key.lowercase() }
    }

    private val logger = LoggerFactory.getLogger(SearchOverlay::class.java)
    private val store by lazy {
        SearchHistoryStore({ with(GsmPaths.default) { resolveFile(searchHistoryFile) } }, HISTORY_CAPACITY)
    }
    private var session: Session? = null
    private var lastContainer: ClosedContainer? = null
    private var nameCache: NameCache? = null

    init {
        action("clear_history", "Clear Recent Searches") { clearHistory() }
        listen<KeyPressEvent>(GsmMod.events, priority = 18) { event ->
            if (event.consumed || ContainerSearch.screenTakesText() || !InputUtil.matchesKey(lookupKey.value, event.key)) return@listen
            if (!GsmMod.skyBlock.inSkyBlock) return@listen
            val lookup = ItemList.hoveredLookup() ?: return@listen
            event.consume()
            ClientFeedback.sendServerCommand(lookup.marketCommand)
        }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            when (screen) {
                is AbstractContainerScreen<*> -> ScreenEvents.remove(screen).register {
                    lastContainer = ClosedContainer(screen.title.string, System.nanoTime())
                }
                is AbstractSignEditScreen -> bind(screen)
            }
        }
    }

    override fun onDisable() {
        session = null
    }

    private fun bind(screen: AbstractSignEditScreen) {
        if (session?.screen !== screen) session = startSession(screen) ?: return
        ScreenEvents.remove(screen).register { if (session?.screen === screen) session = null }
        ScreenEvents.afterExtract(screen).register { _, graphics, mouseX, mouseY, _ -> active(screen)?.let { draw(it, graphics, mouseX, mouseY) } }
        ScreenKeyboardEvents.allowKeyPress(screen).register { _, key -> active(screen)?.let { keyPressed(it, key) } ?: true }
        ScreenKeyboardEvents.allowCharType(screen).register { _, event ->
            val current = active(screen) ?: return@register true
            if (event.isAllowedChatCharacter) edit(current) { insert(event.codepointAsString()) }
            false
        }
        ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
            val current = active(screen) ?: return@register true
            val button = when (event.button()) {
                InputConstants.MOUSE_BUTTON_LEFT -> OverlayButton.LEFT
                InputConstants.MOUSE_BUTTON_RIGHT -> OverlayButton.RIGHT
                else -> return@register false
            }
            click(current, floor(event.x()).toInt(), floor(event.y()).toInt(), button)
            false
        }
        ScreenMouseEvents.allowMouseScroll(screen).register { _, x, y, _, dy ->
            val current = active(screen) ?: return@register true
            val bounds = bounds(screen)
            val window = window(current, bounds)
            if (x < bounds.x || x >= bounds.x + bounds.width || y < bounds.rowsY || y >= bounds.rowsY + window.count * ROW_HEIGHT) return@register true
            val step = -sign(dy).toInt()
            current.offset = SearchResultWindow.fit(current.rows.size, window.count, window.first + step).first
            if (current.selected !in current.offset until current.offset + window.count) current.selected = -1
            false
        }
    }

    private fun active(screen: AbstractSignEditScreen): Session? = session?.takeIf { enabled && it.screen === screen }

    private fun startSession(screen: AbstractSignEditScreen): Session? {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock) return null
        val lines = messages(screen).toList()
        val sign = SearchOverlayLogic.searchSign(lines) ?: return null
        val container = lastContainer?.takeIf { System.nanoTime() - it.closedAt <= signHandoff }
        val location = SearchOverlayLogic.location(container?.title) ?: return null
        val allowed = when (location) {
            SearchLocation.AUCTION -> inAuctionHouse.value
            SearchLocation.BAZAAR -> inBazaar.value
        }
        if (!allowed) return null
        lastContainer = null
        ensureHistoryLoaded()
        return Session(screen, location, sign).also { refreshRows(it) }
    }

    private fun messages(screen: AbstractSignEditScreen): Array<String> = (screen as AbstractSignEditScreenAccess).`gsm$getMessages`()

    private fun keyPressed(current: Session, key: KeyEvent): Boolean {
        when {
            key.isEscape -> {
                messages(current.screen).fill("")
                session = null
                current.screen.onClose()
            }
            key.isConfirmation -> submit(current, current.submission)
            key.isCycleFocus -> {
                val completion = current.rows.getOrNull(current.selected)?.text ?: current.rows.firstOrNull { it.kind == RowKind.SUGGESTION }?.text
                if (completion != null) edit(current) { replace(completion) }
            }
            key.isUp || key.isDown -> {
                current.selected = (current.selected + if (key.isUp) -1 else 1).coerceIn(-1, current.rows.lastIndex)
                current.offset = window(current, bounds(current.screen), current.selected).first
            }
            else -> edit(current) { key(key) }
        }
        return false
    }

    private inline fun edit(current: Session, change: SearchQueryEditor.() -> Unit) {
        val before = current.query
        current.editor.change()
        current.selected = -1
        if (current.query != before) {
            current.offset = 0
            refreshRows(current)
        }
    }

    private fun refreshRows(current: Session) {
        val previous = current.rows.getOrNull(current.selected)?.text
        val cache = names(current.location)
        val suggestions = SearchOverlayLogic.suggestions(current.query, cache.names, maxSuggestions.value.roundToInt())
        val recent = SearchOverlayLogic.filteredHistory(current.query, store.history.recent(current.location), suggestions)
        current.rows = suggestions.map { Row(it, RowKind.SUGGESTION) } + recent.map { Row(it, RowKind.RECENT) }
        current.selected = current.rows.indexOfFirst { it.text == previous }
        current.version = cache.version
        current.repoVersion = cache.repoVersion
        current.offset = window(current, bounds(current.screen), current.selected).first
    }

    private fun names(location: SearchLocation): NameCache {
        val snapshot = GsmMod.prices.currentSnapshot()
        val repo = NeuRepo.index
        val repoVersion = repo?.version
        nameCache?.takeIf { it.location == location && it.version == snapshot.snapshotVersion && it.repoVersion == repoVersion }?.let { return it }
        val ids = when (location) {
            SearchLocation.AUCTION -> snapshot.lowestBin.keys
            SearchLocation.BAZAAR -> snapshot.bazaar.keys
        }
        if (ids.isEmpty()) GsmMod.prices.refreshIfDue()
        val idsByName = SearchOverlayLogic.idsByName(ids, location, repo)
        return NameCache(location, snapshot.snapshotVersion, repoVersion, idsByName).also { nameCache = it }
    }

    private fun icon(name: String): ItemStack? =
        nameCache?.idsByLowercaseName?.get(name.lowercase())?.let(HudItems::icon)

    private fun submit(current: Session, value: String) {
        val array = messages(current.screen)
        val text = SearchOverlayLogic.normalizeQuery(value).take(SearchOverlayLogic.maxQueryLength(current.sign.inputLines))
        if (store.history.record(current.location, text)) saveHistory()
        SearchOverlayLogic.signLines(text, current.sign.inputLines).forEachIndexed { index, line ->
            array[index] = line
        }
        session = null
        current.screen.onClose()
    }

    private fun bounds(screen: AbstractSignEditScreen): PanelBounds {
        val font = Minecraft.getInstance().font
        val width = PANEL_WIDTH.coerceAtMost(screen.width - 2 * PADDING)
        val x = (screen.width - width) / 2
        val y = (screen.height / 6).coerceAtLeast(PADDING)
        val inputY = y + PADDING + font.lineHeight + 4
        val searchX = x + width - PADDING - font.width(SEARCH_LABEL) - 10
        return PanelBounds(x, y, width, inputY, searchX, inputY + INPUT_HEIGHT + 6 + HINT_HEIGHT)
    }

    private fun window(current: Session, bounds: PanelBounds, reveal: Int = -1): SearchResultWindow {
        val capacity = ((current.screen.height - PADDING - bounds.rowsY) / ROW_HEIGHT).coerceAtLeast(0)
        return SearchResultWindow.fit(current.rows.size, capacity, current.offset, reveal)
    }

    private fun placedRows(current: Session, bounds: PanelBounds): List<PlacedRow> {
        val window = window(current, bounds, current.selected)
        return List(window.count) { visible ->
            val index = window.first + visible
            PlacedRow(current.rows[index], index, bounds.rowsY + visible * ROW_HEIGHT)
        }
    }

    private fun draw(current: Session, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        if (GsmMod.prices.snapshotVersion != current.version || NeuRepo.index?.version != current.repoVersion) refreshRows(current)
        val font = Minecraft.getInstance().font
        val screen = current.screen
        val bounds = bounds(screen)
        val rows = placedRows(current, bounds)
        current.drawnRows = rows
        val bottom = minOf(screen.height, bounds.rowsY + rows.size * ROW_HEIGHT + PADDING)
        graphics.nextStratum()
        graphics.fill(0, 0, screen.width, screen.height, UiTheme.frame)
        RoundedBoxes.outlined(graphics, bounds.x, bounds.y, bounds.x + bounds.width, bottom, UiTheme.panel, UiTheme.outline)
        val title = "${current.location.label} Search"
        graphics.text(font, title, bounds.x + PADDING, bounds.y + PADDING, UiTheme.text, false)
        val hintX = bounds.x + 2 * PADDING + font.width(title)
        val shortcuts = "tab completes, enter searches"
        if (hintX + font.width(shortcuts) <= bounds.x + bounds.width - PADDING) {
            graphics.text(font, shortcuts, hintX, bounds.y + PADDING, UiTheme.muted, false)
        }

        val inputRight = bounds.searchX - 4
        RoundedBoxes.outlined(
            graphics, bounds.x + PADDING, bounds.inputY, inputRight, bounds.inputY + INPUT_HEIGHT, UiTheme.input, UiTheme.accent, RoundedBoxes.CONTROL_RADIUS,
        )
        val textY = bounds.inputY + (INPUT_HEIGHT - font.lineHeight) / 2 + 1
        val textWidth = (inputRight - bounds.x - 2 * PADDING - 6).coerceAtLeast(0)
        val editor = current.editor
        val prefix = current.query.substring(0, editor.caret)
        val start = editor.caret - font.plainSubstrByWidth(prefix, textWidth, true).length
        val visible = font.plainSubstrByWidth(current.query.substring(start), textWidth)
        val textX = bounds.x + PADDING + 4
        fun position(index: Int) = textX + font.width(visible.take((index - start).coerceIn(0, visible.length)))
        val caretX = position(editor.caret)
        if (editor.anchor != editor.caret) {
            val anchorX = position(editor.anchor)
            graphics.fill(minOf(anchorX, caretX), textY - 1, maxOf(anchorX, caretX), textY + font.lineHeight, UiTheme.selected)
        }
        if (current.query.isEmpty()) graphics.text(font, "Type an item name", textX, textY, UiTheme.muted, false)
        else graphics.text(font, visible, textX, textY, UiTheme.text, false)
        if (System.currentTimeMillis() / 500 % 2 == 0L) graphics.fill(caretX, textY - 1, caretX + 1, textY + font.lineHeight, UiTheme.text)
        val searchHovered = mouseX in bounds.searchX until bounds.x + bounds.width - PADDING &&
            mouseY in bounds.inputY until bounds.inputY + INPUT_HEIGHT
        graphics.roundedFill(bounds.searchX, bounds.inputY, bounds.x + bounds.width - PADDING, bounds.inputY + INPUT_HEIGHT,
            if (searchHovered) UiTheme.hover else UiTheme.raised, RoundedBoxes.CONTROL_RADIUS)
        graphics.text(font, SEARCH_LABEL, bounds.searchX + 5, textY, if (searchHovered) UiTheme.text else UiTheme.secondary, false)

        val hint = when {
            current.query.isNotBlank() && nameCache?.names.isNullOrEmpty() ->
                if (System.nanoTime() - current.openedAt < priceWait) "loading prices" else "prices unavailable"
            current.rows.isEmpty() -> if (current.query.isBlank()) "no recent searches" else "no matches"
            rows.any { it.row.kind == RowKind.RECENT } -> "right click a recent search to forget it"
            else -> "suggestions"
        }
        val range = if (rows.isNotEmpty() && rows.size < current.rows.size) "${rows.first().index + 1}-${rows.last().index + 1}/${current.rows.size}" else ""
        val right = bounds.x + bounds.width - PADDING
        val hintWidth = bounds.width - 2 * PADDING - font.width(range) - 4
        graphics.text(font, font.plainSubstrByWidth(hint, hintWidth.coerceAtLeast(0)), bounds.x + PADDING, bounds.rowsY - HINT_HEIGHT, UiTheme.muted, false)
        graphics.text(font, range, right - font.width(range), bounds.rowsY - HINT_HEIGHT, UiTheme.muted, false)
        for (placed in rows) {
            val hovered = mouseX in bounds.x + PADDING until bounds.x + bounds.width - PADDING && mouseY in placed.y until placed.y + ROW_HEIGHT
            if (hovered || placed.index == current.selected) {
                graphics.roundedFill(bounds.x + PADDING, placed.y, bounds.x + bounds.width - PADDING, placed.y + ROW_HEIGHT,
                    if (placed.index == current.selected) UiTheme.selected else UiTheme.hover, RoundedBoxes.CONTROL_RADIUS)
            }
            val kind = if (placed.row.kind == RowKind.RECENT) "recent" else ""
            val rowTextY = placed.y + (ROW_HEIGHT - font.lineHeight) / 2 + 1
            graphics.text(font, kind, right - font.width(kind) - 4, rowTextY, UiTheme.muted, false)
            icon(placed.row.text)?.let { graphics.item(it, bounds.x + PADDING + 2, placed.y + 1) }
            val label = font.plainSubstrByWidth(placed.row.text, (bounds.width - 2 * PADDING - 10 - ICON_SPACE - font.width(kind)).coerceAtLeast(0))
            graphics.text(font, label, bounds.x + PADDING + 2 + ICON_SPACE, rowTextY, if (hovered) UiTheme.text else UiTheme.secondary, false)
        }
    }

    private fun click(current: Session, x: Int, y: Int, button: OverlayButton) {
        val bounds = bounds(current.screen)
        if (button == OverlayButton.LEFT && x in bounds.searchX until bounds.x + bounds.width - PADDING &&
            y in bounds.inputY until bounds.inputY + INPUT_HEIGHT
        ) {
            submit(current, current.submission)
            return
        }
        if (x !in bounds.x + PADDING until bounds.x + bounds.width - PADDING) return
        val placed = current.drawnRows.firstOrNull { y in it.y until it.y + ROW_HEIGHT } ?: return
        when (button) {
            OverlayButton.LEFT -> submit(current, placed.row.text)
            OverlayButton.RIGHT -> if (placed.row.kind == RowKind.RECENT && store.history.remove(current.location, placed.row.text)) {
                saveHistory()
                refreshRows(current)
            }
        }
    }

    private fun ensureHistoryLoaded() {
        val error = store.load() ?: return
        if (store.readable) logger.warn("Recent searches were corrupt, starting fresh", error)
        else logger.warn("Could not read recent searches, not saving them until they load", error)
    }

    private fun saveHistory() {
        try {
            store.save()
        } catch (error: IOException) {
            logger.warn("Could not save recent searches", error)
        }
    }

    private fun clearHistory() {
        ensureHistoryLoaded()
        if (!store.readable) return
        store.history.replaceWith(emptyMap())
        saveHistory()
        session?.let(::refreshRows)
    }
}
