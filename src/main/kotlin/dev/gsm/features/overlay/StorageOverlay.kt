package dev.gsm.features.overlay

import com.google.gson.JsonParser
import com.mojang.serialization.JsonOps
import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.features.render.ContainerSearch
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.mixin.SlotAccess
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import dev.gsm.util.dimSlot
import dev.gsm.util.nowMs
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import dev.gsm.util.stripFormatting
import kotlinx.serialization.json.Json
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.HolderLookup
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException
import kotlin.math.floor
import kotlin.math.roundToInt

internal object StorageOverlay : Feature(
    "storage_overlay", "storage overlay", "browse ender chest pages and backpacks", Category.GENERAL,
), ContainerOverlay {
    private const val TOP_BAR = ContainerOverlays.TOP_BAR
    private const val MARGIN = ContainerOverlays.MARGIN
    private const val PAGE_TOP = TOP_BAR + 4
    private const val INVENTORY_LABEL = "inventory"
    private const val HIDDEN_SLOT = -100_000
    private const val PLACEHOLDER_ROWS = 1
    private const val MATCH_FILL_ALPHA = 0x50
    private const val DIM_ALPHA = 0xB0

    private val maxColumns = slider("columns", "max pages per row", 4.0, 1.0..8.0)
    private val scrollSpeed = group("scrolling") { slider("scroll_speed", "scroll speed", 24.0, 8.0..96.0) }
    private val invertScroll = group("scrolling") { toggle("invert_scroll", "invert scroll") }
    private val keepScroll = group("scrolling") { toggle("keep_scroll", "keep scroll position") }
    private val hideMenuTooltips = toggle("hide_menu_tooltips", "hide page tooltips in vanilla view")

    private class CachedPage(val stored: StoredStoragePage, val items: List<ItemStack>, var persisted: Boolean)

    private data class LayoutKey(
        val width: Int, val height: Int, val top: Int, val columns: Int, val available: Int, val version: Int, val live: StoragePage?, val liveRows: Int,
    )

    private class SlotHome(val x: Int, val y: Int)

    private val logger = LoggerFactory.getLogger(StorageOverlay::class.java)
    private val pages = HashMap<StoragePage, CachedPage>()
    private val profiles = StorageProfileSelector(keepChatPinOnWorldChange = true)
    private var profile: String? = null
    private var loadedKey: String? = null
    private var store: StorageStore? = null
    private var cacheVersion = 0
    private var overlayScreen: AbstractContainerScreen<*>? = null
    private var dismissedScreen: AbstractContainerScreen<*>? = null
    private var navigation = StorageNavigation()
    private var livePage: StoragePage? = null
    private var revealLive = false
    private var knownAvailable = 0
    private val slotHomes = HashMap<Slot, SlotHome>()
    private var scroll = 0
    private var renderedScroll = 0
    private var layoutKey: LayoutKey? = null
    private var layout = StorageLayout.Layout(emptyList(), 0)
    private var matches: StorageSearchMatches<StoragePage>? = null
    private var matchesKey: Triple<String, Int, Boolean>? = null

    init {
        ContainerOverlays.register(this)
        action("clear_cache", "clear cached storage") { clearProfileCache() }.describedAs("current profile")
        GsmMod.events.subscribe<ChatMessageEvent>(enabledCheck = { enabled }) { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let(::changeProfile)
        }
        listen<TabListUpdateEvent>(GsmMod.events) { event -> profiles.tab(event.lines)?.let(::changeProfile) }
        listen<TooltipEvent>(GsmMod.events) { event -> if (hidesMenuTooltip(event.stack)) event.lines.clear() }
        listen<ContainerRenderEvent>(GsmMod.events) { renderLive(it) }
        GsmMod.events.subscribe<WorldChangeEvent> { profiles.worldChanged() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && screen.menu is ChestMenu) bind(screen)
        }
    }

    override fun onDisable() {
        overlayScreen?.let(::restoreSlots)
        overlayScreen = null
        dismissedScreen = null
        livePage = null
    }

    fun cachedItems(): List<ItemStack> {
        if (!enabled || !ensureLoaded()) return emptyList()
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*>
        val menu = screen?.menu as? ChestMenu
        val page = screen?.title?.string?.let(StoragePage::fromTitle)
        val live = if (menu != null && page != null && storageSlotsReady(menu)) liveItems(menu) else null
        return buildList {
            for ((cachedPage, data) in pages) if (cachedPage != page || live == null) addAll(data.items)
            if (live != null) addAll(live)
        }
    }

    @JvmStatic
    fun hidesBackground(screen: AbstractContainerScreen<*>): Boolean =
        showsStorage(screen) || ContainerOverlays.covering(screen) != null

    @JvmStatic
    fun showsLivePage(screen: AbstractContainerScreen<*>): Boolean = showsStorage(screen) && livePage != null

    @JvmStatic
    fun renderOverlay(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int): Boolean {
        if (showsStorage(screen)) {
            draw(screen, graphics, mouseX, mouseY)
            return livePage == null
        }
        val overlay = ContainerOverlays.covering(screen) ?: return false
        overlay.draw(screen, graphics, mouseX, mouseY)
        return true
    }

    private fun hidesMenuTooltip(stack: ItemStack): Boolean {
        if (!hideMenuTooltips.value || !GsmMod.skyBlock.inSkyBlock) return false
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return false
        if (showsStorage(screen) || !StoragePage.isStorageMenu(screen.title.string)) return false
        val slot = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return false
        if (slot.item !== stack || slot.container === Minecraft.getInstance().player?.inventory) return false
        return StorageOverlayTooltips.isPageIcon(stack.hoverName.string)
    }

    internal fun showsStorage(screen: AbstractContainerScreen<*>): Boolean = enabled && screen === overlayScreen

    override fun covers(screen: AbstractContainerScreen<*>) = showsStorage(screen)

    override fun isDismissed(screen: AbstractContainerScreen<*>) =
        screen === dismissedScreen && enabled && GsmMod.skyBlock.inSkyBlock && hasRoom(screen, StoragePage.fromTitle(screen.title.string))

    override fun restore(screen: AbstractContainerScreen<*>) {
        if (!isDismissed(screen)) return
        dismissedScreen = null
        activate(screen, StoragePage.fromTitle(screen.title.string))
    }

    private fun activate(screen: AbstractContainerScreen<*>, page: StoragePage?) {
        if (overlayScreen !== screen) {
            if (page == null && !keepScroll.value) scroll = 0
            layoutKey = null
            layout = StorageLayout.Layout(emptyList(), 0)
        }
        overlayScreen = screen
        livePage = page
        revealLive = page != null
    }

    private fun bind(screen: AbstractContainerScreen<*>) {
        val title = screen.title.string
        val page = StoragePage.fromTitle(title)
        val hasRoom = hasRoom(screen, page)
        if (!hasRoom && overlayScreen === screen) {
            restoreSlots(screen)
            overlayScreen = null
            livePage = null
        }
        if ((page != null || StoragePage.isStorageMenu(title)) && enabled && GsmMod.skyBlock.inSkyBlock && hasRoom && ensureLoaded()) {
            if (screen !== dismissedScreen) {
                if (overlayScreen !== screen) navigation = StorageNavigation()
                activate(screen, page)
            }
            var grab: Int? = null
            var searchPress = false
            ContainerOverlays.captureInput(screen, this, { click ->
                if (!searchPress && click.button == OverlayButton.LEFT) {
                    val bar = scrollbar(screen)
                    if (bar != null && bar.contains(click.x, click.y)) {
                        val offset = click.y - bar.thumbTop(renderedScroll)
                        val anchor = if (offset in 0 until bar.thumbHeight) offset else bar.thumbHeight / 2
                        grab = anchor
                        scroll = bar.scrollAt(click.y, anchor)
                    } else click(screen, click.x, click.y)
                }
            }, { vertical ->
                val client = Minecraft.getInstance()
                val x = client.mouseHandler.getScaledXPos(client.window)
                val y = client.mouseHandler.getScaledYPos(client.window)
                val bar = scrollbar(screen)
                if (bar != null && (pageViewport(screen).contains(x, y) || bar.contains(floor(x).toInt(), floor(y).toInt()))) {
                    val direction = if (invertScroll.value) -1 else 1
                    scroll = (scroll - (vertical * scrollSpeed.value * direction).roundToInt()).coerceIn(0, bar.maxScroll)
                }
            }, { drag ->
                if (drag.button == OverlayButton.LEFT) grab?.let { anchor -> scrollbar(screen)?.let { scroll = it.scrollAt(drag.y, anchor) } }
            }, { release ->
                if (release.button == OverlayButton.LEFT) grab = null
            }, shouldCapturePress = { x, y ->
                searchPress = ContainerSearch.claimClick(screen, x.toDouble(), y.toDouble())
                searchPress || liveSlotAt(screen, x, y) == null
            })
        }
        ScreenEvents.remove(screen).register {
            if (overlayScreen === screen) {
                restoreSlots(screen)
                overlayScreen = null
                livePage = null
            }
            if (dismissedScreen === screen) dismissedScreen = null
            if (enabled && GsmMod.skyBlock.inSkyBlock) capture(screen)
        }
    }

    private fun hasRoom(screen: AbstractContainerScreen<*>, page: StoragePage?): Boolean {
        val storageHeight = contentTop(screen) + StorageLayout.HEADER + StorageLayout.CELL
        val inventoryHeight = if (page == null) 0 else StorageLayout.INVENTORY_HEIGHT + StorageLayout.GAP
        return screen.width >= StorageLayout.PANEL_WIDTH + 2 * MARGIN && contentBottom(screen) >= storageHeight + inventoryHeight
    }

    private fun liveSlotAt(screen: AbstractContainerScreen<*>, x: Int, y: Int): Slot? {
        if (livePage == null) return null
        return screen.menu.slots.firstOrNull { slot ->
            slot in slotHomes && slot.isActive && slot.x != HIDDEN_SLOT &&
                StorageLayout.Cell(slotScreenX(screen, slot) - 1, slotScreenY(screen, slot) - 1).contains(x, y)
        }
    }

    override fun hoveredStack(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): ItemStack? {
        if (ContainerSearch.storageBarRect(screen)?.contains(mouseX.toFloat(), mouseY.toFloat()) == true) return null
        liveSlotAt(screen, mouseX, mouseY)?.let { return it.item.takeUnless(ItemStack::isEmpty) }
        if (!pageViewport(screen).contains(mouseX.toDouble(), mouseY.toDouble())) return null
        val y = mouseY + renderedScroll
        val panel = layout.panels.firstOrNull { it.contains(mouseX, y) } ?: return null
        if (panel.page == livePage && storageSlotsReady(screen.menu as ChestMenu)) return null
        return panel.slotAt(mouseX, y)?.let { pages[panel.page]?.items?.getOrNull(it) }?.takeUnless(ItemStack::isEmpty)
    }

    override fun draw(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val client = Minecraft.getInstance()
        val font = client.font
        val width = screen.width
        val height = screen.height
        val found = currentMatches(screen)

        val current = currentLayout(screen, found)
        val pending = navigation.pending(nowMs())
        val unsearched = if (found == null) 0 else current.panels.count { !found.searched(it.page) }
        val hint = when {
            pending != null -> "opening ${pending.label.lowercase()}"
            unsearched == 1 -> "1 unsearched page"
            unsearched > 1 -> "$unsearched unsearched pages"
            else -> ""
        }
        ContainerOverlays.drawFrame(graphics, screen, "storage", hint, mouseX, mouseY)
        val live = livePage
        val ready = live != null && storageSlotsReady(screen.menu as ChestMenu)
        val inventoryTop = inventoryTop(screen)
        val viewport = pageViewport(screen)
        val viewportTop = viewport.top
        val viewportBottom = viewport.bottom
        val livePanel = live?.let { page -> current.panels.firstOrNull { it.page == page } }
        if (revealLive && livePanel != null) {
            scroll = when {
                livePanel.y - scroll < viewportTop -> livePanel.y - viewportTop
                livePanel.y + livePanel.height - scroll > viewportBottom ->
                    minOf(livePanel.y - viewportTop, livePanel.y + livePanel.height - viewportBottom)
                else -> scroll
            }
            revealLive = false
        }
        val maxScroll = (current.contentHeight - viewport.height).coerceAtLeast(0)
        scroll = scroll.coerceIn(0, maxScroll)
        renderedScroll = scroll
        var hovered: ItemStack? = null
        val mouseInView = viewport.contains(mouseX.toDouble(), mouseY.toDouble())
        val contentMouseY = mouseY + scroll
        val pose = graphics.pose()
        graphics.enableScissor(viewport.left, viewportTop, viewport.right, viewportBottom)
        pose.pushMatrix()
        try {
            pose.translate(0f, -scroll.toFloat())
            for (panel in current.panels) {
                val y = panel.y - scroll
                if (y > viewportBottom || y + panel.height < viewportTop) continue
                val panelHovered = mouseInView && panel.contains(mouseX, contentMouseY)
                val cached = pages[panel.page]
                drawPanel(graphics, panel, cached, panel === livePanel, ready, panel.page == pending, found, panelHovered, mouseX, contentMouseY)?.let { hovered = it }
            }
        } finally {
            pose.popMatrix()
            graphics.disableScissor()
        }
        scrollbar(screen)?.let { drawScrollbar(graphics, it) }
        if (current.panels.isEmpty()) {
            val message = when {
                live == null && !storageSlotsReady(screen.menu as ChestMenu) -> "loading storage pages"
                found == null -> "no storage pages found"
                else -> "no matches"
            }
            graphics.centeredText(font, message, width / 2, height / 2, UiTheme.muted)
        }
        if (live != null) {
            val inventoryLeft = (width - StorageLayout.PANEL_WIDTH) / 2
            drawInventoryPanel(graphics, inventoryLeft, inventoryTop)
            placeSlots(screen, livePanel?.takeIf { ready }, viewportTop, viewportBottom, inventoryLeft + StorageLayout.PADDING, inventoryTop + StorageLayout.HEADER)
        }
        if (live == null) {
            graphics.nextStratum()
            ContainerSearch.drawOverStorage(screen, graphics, found?.total)
        }
        hovered?.let { graphics.setTooltipForNextFrame(font, it, mouseX, mouseY) }
    }

    private fun contentTop(screen: AbstractContainerScreen<*>): Int =
        StorageLayout.contentTop(PAGE_TOP, screen.height, ContainerSearch.storageBarRect(screen))

    private fun contentBottom(screen: AbstractContainerScreen<*>): Int =
        StorageLayout.contentBottom(screen.height, ContainerSearch.storageBarRect(screen))

    private fun inventoryTop(screen: AbstractContainerScreen<*>): Int = contentBottom(screen) - StorageLayout.INVENTORY_HEIGHT

    private fun viewportBottom(screen: AbstractContainerScreen<*>): Int =
        if (livePage == null) contentBottom(screen) else inventoryTop(screen) - StorageLayout.GAP

    private data class PageViewport(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val height: Int get() = bottom - top

        fun contains(x: Double, y: Double): Boolean = x >= left && x < right && y >= top && y < bottom
    }

    private fun pageColumns(screen: AbstractContainerScreen<*>): Int =
        StorageLayout.columns(screen.width - 2 * MARGIN, maxColumns.value.roundToInt())

    private fun pageViewport(screen: AbstractContainerScreen<*>): PageViewport {
        val width = pageColumns(screen) * (StorageLayout.PANEL_WIDTH + StorageLayout.GAP) - StorageLayout.GAP
        val left = (screen.width - width) / 2
        val top = contentTop(screen)
        return PageViewport(left, top, left + width, viewportBottom(screen).coerceAtLeast(top))
    }

    private fun scrollbar(screen: AbstractContainerScreen<*>): StorageLayout.Scrollbar? {
        val view = pageViewport(screen)
        if (view.height <= 0 || layout.contentHeight <= view.height) return null
        return StorageLayout.Scrollbar(view.right + 2, view.top, view.height, layout.contentHeight)
    }

    private fun drawScrollbar(graphics: GuiGraphicsExtractor, bar: StorageLayout.Scrollbar) {
        val thumb = bar.thumbTop(scroll)
        graphics.fill(bar.x, bar.top, bar.x + 3, bar.top + bar.height, UiTheme.raised)
        graphics.fill(bar.x, thumb, bar.x + 3, thumb + bar.thumbHeight, UiTheme.muted)
    }

    private fun drawInventoryPanel(graphics: GuiGraphicsExtractor, left: Int, top: Int) {
        val font = Minecraft.getInstance().font
        val gridX = left + StorageLayout.PADDING
        val gridY = top + StorageLayout.HEADER
        graphics.fill(left, top, left + StorageLayout.PANEL_WIDTH, top + StorageLayout.INVENTORY_HEIGHT, UiTheme.panel)
        graphics.outline(left, top, StorageLayout.PANEL_WIDTH, StorageLayout.INVENTORY_HEIGHT, UiTheme.outline)
        graphics.text(font, INVENTORY_LABEL, gridX, top + 2, UiTheme.secondary, false)
        drawGrid(graphics, gridX, gridY, 3)
        drawGrid(graphics, gridX, gridY + 3 * StorageLayout.CELL + StorageLayout.HOTBAR_GAP, 1)
    }

    private fun drawGrid(graphics: GuiGraphicsExtractor, x: Int, y: Int, rows: Int) {
        val right = x + 9 * StorageLayout.CELL
        val bottom = y + rows * StorageLayout.CELL
        graphics.fill(x, y, right, bottom, UiTheme.input)
        for (row in 1 until rows) {
            val lineY = y + row * StorageLayout.CELL
            graphics.fill(x, lineY, right, lineY + 1, UiTheme.divider)
        }
        for (column in 1 until 9) {
            val lineX = x + column * StorageLayout.CELL
            graphics.fill(lineX, y, lineX + 1, bottom, UiTheme.divider)
        }
    }

    private fun placeSlots(
        screen: AbstractContainerScreen<*>, livePanel: StorageLayout.Panel?, viewportTop: Int, viewportBottom: Int,
        inventoryX: Int, inventoryY: Int,
    ) {
        val access = screen as AbstractContainerScreenAccess
        val left = access.`gsm$getLeftPos`()
        val top = access.`gsm$getTopPos`()
        val pageSize = (screen.menu as ChestMenu).rowCount * 9
        for (slot in screen.menu.slots) {
            slotHomes.getOrPut(slot) { SlotHome(slot.x, slot.y) }
            val cell = when {
                slot.index < StoragePage.NAVIGATION_SLOTS -> null
                slot.index < pageSize -> livePanel?.let { panel ->
                    val index = slot.index - StoragePage.NAVIGATION_SLOTS
                    val cellY = panel.gridY - scroll + index / 9 * StorageLayout.CELL
                    if (cellY < viewportTop || cellY + StorageLayout.CELL > viewportBottom) null
                    else StorageLayout.Cell(panel.gridX + index % 9 * StorageLayout.CELL, cellY)
                }
                else -> StorageLayout.inventoryCell(slot.containerSlot)?.let { StorageLayout.Cell(inventoryX + it.x, inventoryY + it.y) }
            }
            if (cell == null) moveSlot(slot, HIDDEN_SLOT, HIDDEN_SLOT)
            else moveSlot(slot, cell.x + 1 - left, cell.y + 1 - top)
        }
    }

    private fun moveSlot(slot: Slot, x: Int, y: Int) {
        val access = slot as SlotAccess
        access.`gsm$setX`(x)
        access.`gsm$setY`(y)
    }

    private fun restoreSlots(screen: AbstractContainerScreen<*>) {
        for (slot in screen.menu.slots) slotHomes[slot]?.let { moveSlot(slot, it.x, it.y) }
        slotHomes.clear()
    }

    private fun drawPanel(
        graphics: GuiGraphicsExtractor, panel: StorageLayout.Panel, cached: CachedPage?, live: Boolean, ready: Boolean, pending: Boolean,
        found: StorageSearchMatches<StoragePage>?, hovered: Boolean, mouseX: Int, mouseY: Int,
    ): ItemStack? {
        val font = Minecraft.getInstance().font
        val right = panel.x + StorageLayout.PANEL_WIDTH
        val bottom = panel.y + panel.height
        graphics.fill(panel.x, panel.y, right, bottom, UiTheme.panel)
        val border = when {
            live || pending -> UiTheme.accent
            hovered -> UiTheme.secondary
            else -> UiTheme.outline
        }
        graphics.outline(panel.x, panel.y, StorageLayout.PANEL_WIDTH, panel.height, border)
        val label = panel.page.label.lowercase()
        val title = when {
            pending -> "$label (opening)"
            live -> "$label (active)"
            else -> label
        }
        graphics.text(font, title, panel.x + StorageLayout.PADDING, panel.y + 2, if (live) UiTheme.accent else UiTheme.secondary, false)
        if (found != null && found.searched(panel.page)) {
            val count = found.label(panel.page)
            graphics.text(font, count, right - StorageLayout.PADDING - font.width(count), panel.y + 2, UiTheme.secondary, false)
        }
        if (live && ready) {
            drawGrid(graphics, panel.gridX, panel.gridY, panel.rows)
            if (found != null) {
                for (index in 0 until panel.rows * 9) {
                    if (!found.matches(panel.page, index)) continue
                    val x = panel.gridX + index % 9 * StorageLayout.CELL
                    val y = panel.gridY + index / 9 * StorageLayout.CELL
                    graphics.fill(x, y, x + StorageLayout.CELL, y + StorageLayout.CELL, UiTheme.accent(MATCH_FILL_ALPHA))
                }
            }
            return null
        }
        if (cached == null) {
            val gridRight = panel.gridX + 9 * StorageLayout.CELL
            graphics.fill(panel.gridX, panel.gridY, gridRight, panel.gridY + panel.rows * StorageLayout.CELL, UiTheme.input)
            val hint = if (live) "loading items" else if (found != null) "${found.label(panel.page)}, click to load" else "click to load"
            graphics.centeredText(font, hint, (panel.gridX + gridRight) / 2, panel.gridY + 5, UiTheme.muted)
            return null
        }
        drawGrid(graphics, panel.gridX, panel.gridY, panel.rows)
        for (index in cached.items.indices) {
            val stack = cached.items[index]
            if (stack.isEmpty) continue
            val x = panel.gridX + index % 9 * StorageLayout.CELL + 1
            val y = panel.gridY + index / 9 * StorageLayout.CELL + 1
            val matched = found?.matches(panel.page, index)
            if (matched == true) graphics.fill(x - 1, y - 1, x + 17, y + 17, UiTheme.accent(MATCH_FILL_ALPHA))
            graphics.item(stack, x, y)
            graphics.itemDecorations(font, stack, x, y)
            if (matched == false) graphics.fill(x - 1, y - 1, x + 17, y + 17, UiTheme.panel and 0x00FFFFFF or (DIM_ALPHA shl 24))
        }
        if (!hovered) return null
        val slot = panel.slotAt(mouseX, mouseY) ?: return null
        return cached.items.getOrNull(slot)?.takeUnless(ItemStack::isEmpty)
    }

    private fun currentMatches(screen: AbstractContainerScreen<*>): StorageSearchMatches<StoragePage>? {
        val query = ContainerSearch.query
        if (query.isBlank()) return null
        val key = Triple(query, cacheVersion, ContainerSearch.searchesLore)
        if (key != matchesKey) {
            matches = StorageSearchMatches.find(pages.mapValues { it.value.items }, ItemStack::isEmpty, ContainerSearch::matches)
            matchesKey = key
        }
        val cached = matches ?: return null
        val live = livePage ?: return cached
        val menu = screen.menu as ChestMenu
        val items = if (storageSlotsReady(menu)) liveItems(menu) else null
        return cached.withLivePage(live, items, ItemStack::isEmpty, ContainerSearch::matches)
    }

    private fun liveItems(menu: ChestMenu): List<ItemStack> =
        (StoragePage.NAVIGATION_SLOTS until menu.rowCount * 9).map { menu.slots[it].item }

    private fun storageSlotsReady(menu: ChestMenu): Boolean = (0 until menu.rowCount * 9).any { menu.slots[it].hasItem() }

    private fun renderLive(event: ContainerRenderEvent) {
        val screen = event.screen
        val live = livePage ?: return
        if (!showsStorage(screen)) return
        val found = currentMatches(screen)
        if (found != null) dimLiveMisses(event, live, found)
        ContainerSearch.drawOverStorage(screen, event.graphics, found?.total)
    }

    private fun dimLiveMisses(event: ContainerRenderEvent, live: StoragePage, found: StorageSearchMatches<StoragePage>) {
        val screen = event.screen
        val pageSize = (screen.menu as ChestMenu).rowCount * 9
        for (slot in screen.menu.slots) {
            if (slot.index < StoragePage.NAVIGATION_SLOTS || slot.index >= pageSize || !slot.hasItem()) continue
            if (!found.matches(live, slot.index - StoragePage.NAVIGATION_SLOTS)) event.dimSlot(slot, DIM_ALPHA)
        }
    }

    private fun currentLayout(screen: AbstractContainerScreen<*>, found: StorageSearchMatches<StoragePage>?): StorageLayout.Layout {
        val menu = screen.menu as ChestMenu
        val live = livePage
        val known = if (live == null) menuAvailability(menu).also { knownAvailable = it } else liveAvailability(live)
        val available = if (found == null) known else StoragePage.all.foldIndexed(0) { index, mask, page ->
            if (known and (1 shl index) != 0 && (page == live || !found.searched(page) || found.count(page) > 0)) mask or (1 shl index) else mask
        }
        val liveRows = if (live == null) 0 else (menu.rowCount - 1).coerceIn(1, StoredStoragePage.MAX_SIZE / 9)
        val columns = pageColumns(screen)
        val viewport = pageViewport(screen)
        val key = LayoutKey(screen.width, screen.height, viewport.top, columns, available, cacheVersion, live, liveRows)
        if (key == layoutKey) return layout
        val shown = StoragePage.all.filterIndexed { index, _ -> available and (1 shl index) != 0 }
            .map { it to if (it == live) liveRows else pages[it]?.stored?.rows ?: PLACEHOLDER_ROWS }
        layout = StorageLayout.layout(shown, viewport.left, viewport.top, columns)
        layoutKey = key
        return layout
    }

    private fun menuAvailability(menu: ChestMenu): Int {
        var available = 0
        for (index in StoragePage.all.indices) {
            val page = StoragePage.all[index]
            val item = menu.slots.getOrNull(page.menuSlot)?.item ?: continue
            if (!item.isEmpty && page.availableIn(item.hoverName.string)) available = available or (1 shl index)
        }
        return available
    }

    private fun liveAvailability(live: StoragePage): Int {
        val known = if (knownAvailable != 0) knownAvailable
        else StoragePage.all.foldIndexed(0) { index, mask, page -> if (page in pages) mask or (1 shl index) else mask }
        return known or (1 shl StoragePage.all.indexOf(live))
    }

    private fun click(screen: AbstractContainerScreen<*>, x: Int, y: Int) {
        if (ContainerOverlays.hitsVanillaButton(screen, x, y)) {
            restoreSlots(screen)
            overlayScreen = null
            livePage = null
            dismissedScreen = screen
            return
        }
        if (!pageViewport(screen).contains(x.toDouble(), y.toDouble())) return
        val panel = layout.panels.firstOrNull { it.contains(x, y + renderedScroll) } ?: return
        val live = livePage
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val gameMode = client.gameMode ?: return
        if (!navigation.request(panel.page, live, !screen.menu.carried.isEmpty, nowMs())) return
        if (live != null) {
            ClientFeedback.sendServerCommand(panel.page.command)
            return
        }
        gameMode.handleContainerInput(screen.menu.containerId, panel.page.menuSlot, 0, ContainerInput.PICKUP, player)
    }

    private fun capture(screen: AbstractContainerScreen<*>) {
        val title = screen.title.string
        val page = StoragePage.fromTitle(title) ?: return
        val menu = screen.menu as? ChestMenu ?: return
        val size = (menu.rowCount * 9 - StoragePage.NAVIGATION_SLOTS).coerceAtMost(StoredStoragePage.MAX_SIZE)
        if (size <= 0 || !storageSlotsReady(menu)) return
        if (!ensureLoaded()) return
        val ops = registryOps() ?: return
        val stacks = (0 until size).map { menu.slots[StoragePage.NAVIGATION_SLOTS + it].item.copy() }
        val encoded = buildMap {
            for ((index, stack) in stacks.withIndex()) {
                if (stack.isEmpty) continue
                ItemStack.CODEC.encodeStart(ops, stack)
                    .resultOrPartial { logger.warn("Could not encode slot {} of {}: {}", index, page.label, it) }
                    .ifPresent { put(index, Json.parseToJsonElement(it.toString())) }
            }
        }
        val stored = StoredStoragePage(title, size, encoded)
        val previous = pages[page]
        val cached = if (previous != null && previous.stored == stored) previous else CachedPage(stored, stacks, persisted = false).also {
            pages[page] = it
            cacheVersion++
        }
        if (cached.persisted) return
        if (encoded.isEmpty() && stacks.any { !it.isEmpty }) return
        val target = store ?: return
        try {
            target.save(page, stored)
            cached.persisted = true
        } catch (error: Exception) {
            if (error !is IOException && error !is SecurityException) throw error
            logger.warn("Could not save {}", page.label, error)
        }
    }

    private fun changeProfile(name: String) {
        if (profile == name) return
        profile = name
        loadedKey = null
        store = null
        pages.clear()
        knownAvailable = 0
        cacheVersion++
    }

    private fun ensureLoaded(): Boolean {
        val name = profile ?: return false
        val client = Minecraft.getInstance()
        val uuid = client.player?.uuid ?: return false
        val key = "$uuid/$name"
        if (loadedKey == key) return true
        val ops = registryOps() ?: return false
        val (next, loaded) = try {
            val target = StorageStore(GsmPaths.default, uuid, name)
            target to target.load { page, error -> logger.warn("Could not read cached {}", page.label, error) }
        } catch (error: IOException) {
            logger.warn("Could not read cached storage", error)
            return false
        }
        pages.clear()
        for ((page, stored) in loaded) {
            val items = MutableList(stored.size) { ItemStack.EMPTY }
            for ((slot, element) in stored.items) {
                ItemStack.CODEC.parse(ops, JsonParser.parseString(element.toString()))
                    .resultOrPartial { logger.warn("Could not decode slot {} of cached {}: {}", slot, page.label, it) }
                    .ifPresent { items[slot] = it }
            }
            pages[page] = CachedPage(stored, items, persisted = true)
        }
        store = next
        loadedKey = key
        cacheVersion++
        return true
    }

    private fun registryOps() =
        Minecraft.getInstance().connection?.registryAccess()?.let { (it as HolderLookup.Provider).createSerializationContext(JsonOps.INSTANCE) }

    private fun clearProfileCache() {
        try {
            store?.clear()
        } catch (error: IOException) {
            logger.warn("Could not clear cached storage", error)
        }
        pages.clear()
        cacheVersion++
    }

    private fun reset() {
        profiles.clear()
        profile = null
        loadedKey = null
        store = null
        pages.clear()
        overlayScreen = null
        dismissedScreen = null
        livePage = null
        knownAvailable = 0
        slotHomes.clear()
        cacheVersion++
    }
}

internal object StorageOverlayTooltips {
    private val pageIconNames = listOf("Backpack", "Ender Chest", "Locked Page")

    fun isPageIcon(name: String): Boolean {
        val clean = stripFormatting(name)
        return pageIconNames.any { it in clean }
    }
}
