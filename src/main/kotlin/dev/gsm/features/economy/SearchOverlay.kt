package dev.gsm.features.economy

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.general.WikiLookupLogic
import dev.gsm.features.overlay.OverlayButton
import dev.gsm.features.render.ContainerSearch
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen
import net.minecraft.client.input.KeyEvent
import org.slf4j.LoggerFactory
import java.io.IOException
import java.lang.reflect.Field
import java.time.Duration
import kotlin.math.roundToInt

internal object SearchOverlay : Feature(
    "search_overlay", "Search Overlay", "item search with suggestions for auction house and bazaar search signs", Category.ECONOMY,
) {
    private const val HISTORY_CAPACITY = 10
    private const val PANEL_WIDTH = 260
    private const val ROW_HEIGHT = 13
    private const val INPUT_HEIGHT = 18
    private const val PADDING = 8
    private const val SEARCH_LABEL = "search"
    private val signHandoff = Duration.ofSeconds(2).toNanos()

    private val inAuctionHouse = toggle("auction_house", "Auction House search", true)
    private val inBazaar = toggle("bazaar", "Bazaar search", true)
    private val maxSuggestions = slider("suggestions", "Suggestions", 8.0, 1.0..15.0)
    private val lookupKey = keybind("market_lookup_key", "search hovered item key").describedAs("opens the bazaar or auction search for it")

    private enum class RowKind { SUGGESTION, RECENT }

    private data class Row(val text: String, val kind: RowKind)

    private data class PlacedRow(val row: Row, val index: Int, val y: Int)

    private class ClosedContainer(val title: String, val closedAt: Long)

    private class Session(val screen: AbstractSignEditScreen, val location: SearchLocation, val sign: SearchSign) {
        var query = sign.currentQuery
        var selected = -1
        var rows: List<Row> = emptyList()
    }

    private class PanelBounds(val x: Int, val y: Int, val width: Int, val inputY: Int, val searchX: Int, val rowsY: Int)

    private class NameCache(val location: SearchLocation, val version: Long, val names: List<String>)

    private val logger = LoggerFactory.getLogger(SearchOverlay::class.java)
    private val messagesField: Field? by lazy {
        try {
            AbstractSignEditScreen::class.java.getDeclaredField("messages").apply { isAccessible = true }
        } catch (error: ReflectiveOperationException) {
            logger.warn("Sign text is unavailable, Search Overlay is inactive", error)
            null
        }
    }
    private val store by lazy {
        SearchHistoryStore(FabricLoader.getInstance().configDir.resolve("gsm/search-history.json"), HISTORY_CAPACITY)
    }
    private var session: Session? = null
    private var lastContainer: ClosedContainer? = null
    private var nameCache: NameCache? = null

    init {
        action("clear_history", "Clear recent searches") { clearHistory() }
        listen<KeyPressEvent>(GsmMod.events, priority = 18) { event ->
            if (event.consumed || ContainerSearch.screenTakesText() || !InputUtil.matchesKey(lookupKey.value, event.key)) return@listen
            if (!GsmMod.skyBlock.inSkyBlock) return@listen
            val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return@listen
            val stack = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`()?.item?.takeUnless { it.isEmpty } ?: return@listen
            val metadata = SkyBlockItemUtil.metadata(stack)
            val query = WikiLookupLogic.query(metadata.id, metadata.marketId, metadata.displayName) ?: return@listen
            event.consume()
            val onBazaar = metadata.marketId?.let { GsmMod.prices.bazaarPrice(it) } != null
            ClientFeedback.sendServerCommand(if (onBazaar) "bz $query" else "ahs $query")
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
            if (event.isAllowedChatCharacter) edit(current, current.query + event.codepointAsString())
            false
        }
        ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
            val current = active(screen) ?: return@register true
            val button = when (event.button()) {
                InputConstants.MOUSE_BUTTON_LEFT -> OverlayButton.LEFT
                InputConstants.MOUSE_BUTTON_RIGHT -> OverlayButton.RIGHT
                else -> return@register false
            }
            click(current, event.x().roundToInt(), event.y().roundToInt(), button)
            false
        }
    }

    private fun active(screen: AbstractSignEditScreen): Session? = session?.takeIf { enabled && it.screen === screen }

    private fun startSession(screen: AbstractSignEditScreen): Session? {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock) return null
        val lines = messages(screen)?.map { it as? String ?: "" } ?: return null
        val sign = SearchOverlayLogic.searchSign(lines) ?: return null
        val container = lastContainer?.takeIf { System.nanoTime() - it.closedAt <= signHandoff }
        val location = SearchOverlayLogic.location(container?.title) ?: return null
        val allowed = when (location) {
            SearchLocation.AUCTION -> inAuctionHouse.value
            SearchLocation.BAZAAR -> inBazaar.value
        }
        if (!allowed) return null
        ensureHistoryLoaded()
        return Session(screen, location, sign).also { refreshRows(it) }
    }

    private fun messages(screen: AbstractSignEditScreen): Array<*>? = messagesField?.get(screen) as? Array<*>

    private fun keyPressed(current: Session, key: KeyEvent): Boolean {
        when {
            key.isEscape -> return true
            key.isConfirmation -> submit(current, current.rows.getOrNull(current.selected)?.text ?: current.query)
            key.isCycleFocus -> {
                val completion = current.rows.getOrNull(current.selected)?.text
                    ?: current.rows.firstOrNull { it.kind == RowKind.SUGGESTION }?.text
                if (completion != null) edit(current, completion)
            }
            key.isUp -> current.selected = (current.selected - 1).coerceAtLeast(-1)
            key.isDown -> current.selected = (current.selected + 1).coerceAtMost(current.rows.lastIndex)
            key.isPaste -> edit(current, current.query + Minecraft.getInstance().keyboardHandler.clipboard.replace('\n', ' '))
            key.key() == InputConstants.KEY_BACKSPACE -> edit(current, deleteBack(current.query, key.hasControlDown()))
        }
        return false
    }

    private fun deleteBack(query: String, word: Boolean): String {
        if (query.isEmpty()) return query
        if (word) return query.trimEnd().substringBeforeLast(' ', "").let { if (it.isEmpty()) it else "$it " }
        return query.substring(0, query.offsetByCodePoints(query.length, -1))
    }

    private fun edit(current: Session, value: String) {
        val text = value.take(SearchOverlayLogic.maxQueryLength(current.sign.inputLines))
        if (text == current.query) return
        current.query = text
        current.selected = -1
        refreshRows(current)
    }

    private fun refreshRows(current: Session) {
        val suggestions = SearchOverlayLogic.suggestions(current.query, names(current.location), maxSuggestions.value.roundToInt())
        val recent = store.history.recent(current.location).filter { it !in suggestions }
        current.rows = suggestions.map { Row(it, RowKind.SUGGESTION) } + recent.map { Row(it, RowKind.RECENT) }
        current.selected = current.selected.coerceAtMost(current.rows.lastIndex)
    }

    private fun names(location: SearchLocation): List<String> {
        val snapshot = GsmMod.prices.currentSnapshot()
        nameCache?.takeIf { it.location == location && it.version == snapshot.snapshotVersion }?.let { return it.names }
        val ids = when (location) {
            SearchLocation.AUCTION -> snapshot.lowestBin.keys
            SearchLocation.BAZAAR -> snapshot.bazaar.keys
        }
        if (ids.isEmpty()) GsmMod.prices.refreshIfDue()
        val names = SearchOverlayLogic.itemNames(ids, location)
        nameCache = NameCache(location, snapshot.snapshotVersion, names)
        return names
    }

    private fun submit(current: Session, value: String) {
        val array = messages(current.screen) ?: return
        val text = SearchOverlayLogic.normalizeQuery(value).take(SearchOverlayLogic.maxQueryLength(current.sign.inputLines))
        if (store.history.record(current.location, text)) saveHistory()
        SearchOverlayLogic.signLines(text, current.sign.inputLines).forEachIndexed { index, line ->
            if (index < array.size) java.lang.reflect.Array.set(array, index, line)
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
        return PanelBounds(x, y, width, inputY, searchX, inputY + INPUT_HEIGHT + 6)
    }

    private fun placedRows(current: Session, bounds: PanelBounds): List<PlacedRow> {
        val font = Minecraft.getInstance().font
        var y = bounds.rowsY
        var previous: RowKind? = null
        return current.rows.mapIndexed { index, row ->
            if (row.kind != previous) {
                y += font.lineHeight + 3
                previous = row.kind
            }
            PlacedRow(row, index, y).also { y += ROW_HEIGHT }
        }
    }

    private fun draw(current: Session, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val font = Minecraft.getInstance().font
        val screen = current.screen
        val bounds = bounds(screen)
        val rows = placedRows(current, bounds)
        val bottom = (rows.lastOrNull()?.y?.plus(ROW_HEIGHT) ?: (bounds.rowsY + font.lineHeight + 3)) + PADDING
        graphics.nextStratum()
        graphics.fill(0, 0, screen.width, screen.height, UiTheme.frame)
        graphics.fill(bounds.x, bounds.y, bounds.x + bounds.width, bottom, UiTheme.panel)
        graphics.outline(bounds.x, bounds.y, bounds.width, bottom - bounds.y, UiTheme.outline)
        val title = "${current.location.label} search"
        graphics.text(font, title, bounds.x + PADDING, bounds.y + PADDING, UiTheme.text, false)
        graphics.text(font, "tab completes, enter searches", bounds.x + PADDING + font.width(title) + 8, bounds.y + PADDING, UiTheme.muted, false)

        val inputRight = bounds.searchX - 4
        graphics.fill(bounds.x + PADDING, bounds.inputY, inputRight, bounds.inputY + INPUT_HEIGHT, UiTheme.input)
        graphics.outline(bounds.x + PADDING, bounds.inputY, inputRight - bounds.x - PADDING, INPUT_HEIGHT, UiTheme.accent)
        val textY = bounds.inputY + (INPUT_HEIGHT - font.lineHeight) / 2 + 1
        val textWidth = inputRight - bounds.x - 2 * PADDING - 6
        if (current.query.isEmpty()) {
            graphics.text(font, "type an item name", bounds.x + PADDING + 4, textY, UiTheme.muted, false)
        } else {
            val visible = font.plainSubstrByWidth(current.query, textWidth, true)
            graphics.text(font, visible, bounds.x + PADDING + 4, textY, UiTheme.text, false)
        }
        if (System.currentTimeMillis() / 500 % 2 == 0L) {
            val caretX = bounds.x + PADDING + 4 + font.width(font.plainSubstrByWidth(current.query, textWidth, true))
            graphics.fill(caretX, textY - 1, caretX + 1, textY + font.lineHeight, UiTheme.text)
        }
        val searchHovered = mouseX in bounds.searchX until bounds.x + bounds.width - PADDING &&
            mouseY in bounds.inputY until bounds.inputY + INPUT_HEIGHT
        graphics.fill(bounds.searchX, bounds.inputY, bounds.x + bounds.width - PADDING, bounds.inputY + INPUT_HEIGHT,
            if (searchHovered) UiTheme.hover else UiTheme.raised)
        graphics.text(font, SEARCH_LABEL, bounds.searchX + 5, textY, if (searchHovered) UiTheme.text else UiTheme.secondary, false)

        if (rows.isEmpty()) {
            val hint = if (current.query.isEmpty()) "no recent searches" else "no matching items"
            graphics.text(font, hint, bounds.x + PADDING, bounds.rowsY + 3, UiTheme.muted, false)
            return
        }
        var previous: RowKind? = null
        for (placed in rows) {
            if (placed.row.kind != previous) {
                previous = placed.row.kind
                val header = if (placed.row.kind == RowKind.SUGGESTION) "suggestions" else "recent, right click to forget"
                graphics.text(font, header, bounds.x + PADDING, placed.y - font.lineHeight - 1, UiTheme.muted, false)
            }
            val hovered = mouseX in bounds.x + PADDING until bounds.x + bounds.width - PADDING && mouseY in placed.y until placed.y + ROW_HEIGHT
            if (hovered || placed.index == current.selected) {
                graphics.fill(bounds.x + PADDING, placed.y, bounds.x + bounds.width - PADDING, placed.y + ROW_HEIGHT,
                    if (placed.index == current.selected) UiTheme.selected else UiTheme.hover)
            }
            val label = font.plainSubstrByWidth(placed.row.text, bounds.width - 2 * PADDING - 8)
            graphics.text(font, label, bounds.x + PADDING + 4, placed.y + 3, if (hovered) UiTheme.text else UiTheme.secondary, false)
        }
    }

    private fun click(current: Session, x: Int, y: Int, button: OverlayButton) {
        val bounds = bounds(current.screen)
        if (button == OverlayButton.LEFT && x in bounds.searchX until bounds.x + bounds.width - PADDING &&
            y in bounds.inputY until bounds.inputY + INPUT_HEIGHT
        ) {
            submit(current, current.query)
            return
        }
        if (x !in bounds.x + PADDING until bounds.x + bounds.width - PADDING) return
        val placed = placedRows(current, bounds).firstOrNull { y in it.y until it.y + ROW_HEIGHT } ?: return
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
