package dev.gsm.features.inventory

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.inventory.itemlist.RecipeButton
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.mixin.SlotAccess
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.ui.skija.roundedFill
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ContainerOverlay
import dev.gsm.util.ContainerOverlays
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.InputUtil
import dev.gsm.util.OverlayButton
import dev.gsm.util.dimSlot
import dev.gsm.util.nowMs
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import kotlin.math.floor
import kotlin.math.roundToInt

@GsmFeature
internal object StorageOverlay : Feature(
    "storage_overlay", "Storage Overlay", "browse ender chest pages and backpacks", Category.INVENTORY,
), ContainerOverlay {
    private const val MARGIN = ContainerOverlays.MARGIN
    private const val INVENTORY_LABEL = "Inventory"
    private const val PLAIN_MENU_LABEL = "Edit Backpacks"
    private const val HIDDEN_SLOT = -100_000
    private const val PLACEHOLDER_ROWS = 1
    private const val MATCH_FILL_ALPHA = 0x50
    private const val DIM_ALPHA = 0xB0

    private val maxColumns = slider("columns", "Max Pages per Row", 4.0, 1.0..8.0)
    private val scrollSpeed = group("Scrolling") { slider("scroll_speed", "Scroll Speed", 24.0, 8.0..96.0) }
    private val invertScroll = group("Scrolling") { toggle("invert_scroll", "Invert Scroll") }
    private val keepScroll = group("Scrolling") { toggle("keep_scroll", "Keep Scroll Position") }
    private val hideMenuTooltips = toggle("hide_menu_tooltips", "Hide Vanilla Page Tooltips")
    private val savedKey = keybind("saved_key", "Saved Storage Key")

    private data class LayoutKey(
        val width: Int, val height: Int, val top: Int, val columns: Int, val available: Int, val version: Int, val live: StoragePage?, val liveRows: Int,
    )

    private class SlotHome(val x: Int, val y: Int)

    private val pages get() = StorageStore.pages
    private var overlayScreen: AbstractContainerScreen<*>? = null
    private var navigation = StorageNavigation()
    private var livePage: StoragePage? = null
    private var plainMenu = false
    private var rename: StoragePageRename? = null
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
        action("clear_cache", "Clear Cached Storage") { StorageStore.clear() }.describedAs("current profile")
        listen<TooltipEvent>(GsmMod.events) { event -> if (hidesMenuTooltip(event.stack)) event.lines.clear() }
        listen<ContainerRenderEvent>(GsmMod.events) { renderLive(it) }
        listen<ClientTickEvent>(GsmMod.events) { event -> if (plainMenu && event.client.gui.screen() == null) plainMenu = false }
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (event.consumed || !InputUtil.matchesKey(savedKey.value, event.key) || Minecraft.getInstance().gui.screen() != null) return@listen
            event.consumeWithText()
            openSaved()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && screen.menu is ChestMenu) bind(screen)
        }
    }

    override fun onDisable() {
        rename?.finish(save = true)
        rename = null
        plainMenu = false
        overlayScreen?.let(::restoreSlots)
        overlayScreen = null
        livePage = null
    }

    @GsmCommand
    internal fun savedCommand(): LiteralArgumentBuilder<FabricClientCommandSource> = literal("storage", "shows your saved storage pages").executes { context ->
        context.source.client.schedule(::openSaved)
        1
    }

    private fun openSaved() {
        when {
            !enabled -> ClientFeedback.sendClientMessage("enable storage overlay to see saved pages")
            !GsmMod.skyBlock.inSkyBlock || !StorageStore.prepare() -> ClientFeedback.sendClientMessage("join skyblock to see saved pages")
            else -> Minecraft.getInstance().gui.setScreen(StorageBrowserScreen())
        }
    }

    internal fun savedPages(): List<StoragePage> = StoragePage.all.filterIndexed { index, page ->
        page in pages && (knownAvailable == 0 || knownAvailable and (1 shl index) != 0)
    }

    fun cachedItems(): List<ItemStack> {
        if (!enabled || !StorageStore.prepare()) return emptyList()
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
            if (livePage != null) return false
            return true
        }
        val overlay = ContainerOverlays.covering(screen) ?: return false
        overlay.draw(screen, graphics, mouseX, mouseY)
        return true
    }

    private fun hidesMenuTooltip(stack: ItemStack): Boolean {
        if (!hideMenuTooltips.value || !GsmMod.skyBlock.inSkyBlock) return false
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return false
        if (plainMenu || showsStorage(screen) || !StoragePage.isStorageMenu(screen.title.string)) return false
        val slot = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return false
        if (slot.item !== stack || slot.container === Minecraft.getInstance().player?.inventory) return false
        return StorageOverlayTooltips.isPageIcon(stack.hoverName.string)
    }

    internal fun showsStorage(screen: AbstractContainerScreen<*>): Boolean = enabled && screen === overlayScreen

    override fun covers(screen: AbstractContainerScreen<*>) = showsStorage(screen)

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
        val menu = StoragePage.isStorageMenu(title)
        val hasRoom = hasRoom(screen, page)
        rename?.finish(save = true)
        rename = null
        if (page != null) plainMenu = false
        if (!hasRoom && overlayScreen === screen) {
            restoreSlots(screen)
            overlayScreen = null
            livePage = null
        }
        if ((page != null || menu && !plainMenu) && enabled && GsmMod.skyBlock.inSkyBlock && hasRoom && StorageStore.prepare()) {
            if (overlayScreen !== screen) navigation = StorageNavigation()
            activate(screen, page)
            val renaming = StoragePageRename(screen)
            rename = renaming
            val grab = StorageLayout.ScrollbarGrab()
            var searchPress = false
            ContainerOverlays.captureInput(screen, this, { click ->
                val bar = scrollbar(screen)
                when {
                    searchPress -> Unit
                    click.button == OverlayButton.RIGHT -> headerAt(screen, click.x, click.y)?.let(renaming::start)
                    livePage == null && plainMenuButton(screen).contains(click.x, click.y) -> showPlainMenu()
                    bar != null && bar.contains(click.x, click.y) -> scroll = grab.press(bar, click.y, renderedScroll)
                    else -> click(screen, click.x, click.y)
                }
            }, { vertical ->
                val client = Minecraft.getInstance()
                val x = floor(client.mouseHandler.getScaledXPos(client.window)).toInt()
                val y = floor(client.mouseHandler.getScaledYPos(client.window)).toInt()
                val bar = scrollbar(screen)
                if (bar != null && (pageViewport(screen).contains(x, y) || bar.contains(x, y))) scroll = scrolled(scroll, vertical, bar)
            }, { drag ->
                if (drag.button == OverlayButton.LEFT) grab.drag(scrollbar(screen), drag.y)?.let { scroll = it }
            }, { release ->
                if (release.button == OverlayButton.LEFT) grab.release()
            }, shouldCapturePress = { x, y ->
                if (renaming.claimPress(x, y)) false
                else {
                    searchPress = ContainerSearch.claimClick(screen, x.toDouble(), y.toDouble())
                    searchPress || liveSlotAt(screen, x, y) == null
                }
            })
            ScreenKeyboardEvents.allowKeyPress(screen).register { _, key -> !renaming.keyPressed(key) }
        }
        ScreenEvents.remove(screen).register {
            rename?.finish(save = true)
            rename = null
            if (menu && plainMenu) knownAvailable = menuAvailability(screen.menu as ChestMenu)
            if (overlayScreen === screen) {
                restoreSlots(screen)
                overlayScreen = null
                livePage = null
            }
        }
    }

    private fun hasRoom(screen: AbstractContainerScreen<*>, page: StoragePage?): Boolean {
        val storageHeight = contentTop(screen) + StorageLayout.HEADER + StorageLayout.CELL
        val inventoryHeight = if (page == null) 0 else StorageLayout.INVENTORY_HEIGHT + StorageLayout.GAP
        return screen.width >= StorageLayout.PANEL_WIDTH + 2 * MARGIN && contentBottom(screen, page) >= storageHeight + inventoryHeight
    }

    private fun showPlainMenu() {
        plainMenu = true
        overlayScreen = null
    }

    private fun plainMenuButton(screen: AbstractContainerScreen<*>): RecipeButton<Unit> {
        val width = Minecraft.getInstance().font.width(PLAIN_MENU_LABEL) + 2 * StorageLayout.PADDING
        val bounds = StorageLayout.cornerButton(screen.width, screen.height, width, RecipeButton.HEIGHT, ContainerSearch.storageBarRect(screen))
        return RecipeButton(Unit, bounds.x, bounds.y, bounds.width, PLAIN_MENU_LABEL)
    }

    private fun headerAt(screen: AbstractContainerScreen<*>, x: Int, y: Int): StoragePage? =
        if (pageViewport(screen).contains(x, y)) layout.panels.firstOrNull { it.headerContains(x, y + renderedScroll) }?.page else null

    internal fun scrolled(scroll: Int, vertical: Double, bar: StorageLayout.Scrollbar): Int {
        val direction = if (invertScroll.value) -1 else 1
        return (scroll - (vertical * scrollSpeed.value * direction).roundToInt()).coerceIn(0, bar.maxScroll)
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
        if (!pageViewport(screen).contains(mouseX, mouseY)) return null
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

        val pending = navigation.pending(nowMs())
        val current = currentLayout(screen, found, pending)
        ContainerOverlays.drawBackdrop(graphics, screen)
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
        val mouseInView = viewport.contains(mouseX, mouseY)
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
        rename?.draw(graphics, current, viewport, scroll, mouseX, mouseY)
        scrollbar(screen)?.let { drawScrollbar(graphics, it, scroll) }
        if (current.panels.isEmpty()) {
            val message = when {
                live == null && !storageSlotsReady(screen.menu as ChestMenu) -> "loading storage pages"
                found == null -> "No storage pages found"
                else -> "No matches"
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
            plainMenuButton(screen).draw(graphics, font, mouseX, mouseY)
        }
        val item = hovered
        if (item != null) graphics.setTooltipForNextFrame(font, item, mouseX, mouseY)
        else if (rename?.page == null && headerAt(screen, mouseX, mouseY) != null) drawRenameTip(graphics, mouseX, mouseY)
    }

    internal fun drawRenameTip(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) =
        graphics.setTooltipForNextFrame(Minecraft.getInstance().font, Component.literal("Right click to rename"), mouseX, mouseY)

    private fun contentTop(screen: AbstractContainerScreen<*>): Int =
        StorageLayout.contentTop(MARGIN, screen.height, ContainerSearch.storageBarRect(screen))

    private fun contentBottom(screen: AbstractContainerScreen<*>, page: StoragePage? = livePage): Int {
        val bottom = StorageLayout.contentBottom(screen.height, ContainerSearch.storageBarRect(screen))
        return if (page == null) minOf(bottom, plainMenuButton(screen).y - StorageLayout.GAP) else bottom
    }

    private fun inventoryTop(screen: AbstractContainerScreen<*>): Int = contentBottom(screen) - StorageLayout.INVENTORY_HEIGHT

    private fun viewportBottom(screen: AbstractContainerScreen<*>): Int =
        if (livePage == null) contentBottom(screen) else inventoryTop(screen) - StorageLayout.GAP

    internal fun pageColumns(screenWidth: Int): Int = StorageLayout.columns(screenWidth - 2 * MARGIN, maxColumns.value.roundToInt())

    private fun pageViewport(screen: AbstractContainerScreen<*>): StorageLayout.Viewport =
        StorageLayout.viewport(screen.width, pageColumns(screen.width), contentTop(screen), viewportBottom(screen))

    private fun scrollbar(screen: AbstractContainerScreen<*>): StorageLayout.Scrollbar? = pageViewport(screen).scrollbar(layout.contentHeight)

    internal fun drawScrollbar(graphics: GuiGraphicsExtractor, bar: StorageLayout.Scrollbar, scroll: Int) {
        val thumb = bar.thumbTop(scroll)
        graphics.roundedFill(bar.x, bar.top, bar.x + 3, bar.top + bar.height, UiTheme.raised, RoundedBoxes.CONTROL_RADIUS)
        graphics.roundedFill(bar.x, thumb, bar.x + 3, thumb + bar.thumbHeight, UiTheme.muted, RoundedBoxes.CONTROL_RADIUS)
    }

    private fun drawInventoryPanel(graphics: GuiGraphicsExtractor, left: Int, top: Int) {
        val font = Minecraft.getInstance().font
        val gridX = left + StorageLayout.PADDING
        val gridY = top + StorageLayout.HEADER
        RoundedBoxes.outlined(
            graphics, left, top, left + StorageLayout.PANEL_WIDTH, top + StorageLayout.INVENTORY_HEIGHT, UiTheme.panel, UiTheme.outline,
        )
        graphics.text(font, INVENTORY_LABEL, gridX, top + StorageLayout.HEADER_TEXT_INSET, UiTheme.secondary, false)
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

    internal fun drawPanel(
        graphics: GuiGraphicsExtractor, panel: StorageLayout.Panel, cached: StorageStore.CachedPage?, live: Boolean, ready: Boolean, pending: Boolean,
        found: StorageSearchMatches<StoragePage>?, hovered: Boolean, mouseX: Int, mouseY: Int,
    ): ItemStack? {
        val font = Minecraft.getInstance().font
        val right = panel.x + StorageLayout.PANEL_WIDTH
        val bottom = panel.y + panel.height
        val border = when {
            live || pending -> UiTheme.accent
            hovered -> UiTheme.secondary
            else -> UiTheme.outline
        }
        RoundedBoxes.outlined(graphics, panel.x, panel.y, right, bottom, UiTheme.panel, border)
        val title = panelTitle(panel.page, live, pending, found)
        graphics.text(font, title, panel.x + StorageLayout.PADDING, panel.y + StorageLayout.HEADER_TEXT_INSET, if (live) UiTheme.accent else UiTheme.secondary, false)
        if (found != null && found.searched(panel.page)) {
            val count = found.label(panel.page)
            graphics.text(font, count, right - StorageLayout.PADDING - font.width(count), panel.y + StorageLayout.HEADER_TEXT_INSET, UiTheme.secondary, false)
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

    private fun panelTitle(page: StoragePage, live: Boolean, pending: Boolean, found: StorageSearchMatches<StoragePage>?): String {
        val font = Minecraft.getInstance().font
        val name = StorageStore.title(page)
        val title = when {
            pending -> "$name (opening)"
            live -> "$name (active)"
            else -> name
        }
        val count = if (found != null && found.searched(page)) font.width(found.label(page)) + StorageLayout.GAP else 0
        return font.plainSubstrByWidth(title, StorageLayout.PANEL_WIDTH - 2 * StorageLayout.PADDING - count)
    }

    internal fun livePageHeaderSpace(screen: AbstractContainerScreen<*>): ContainerPanelBounds? {
        val live = livePage?.takeUnless { it == rename?.page } ?: return null
        val panel = layout.panels.firstOrNull { it.page == live } ?: return null
        val font = Minecraft.getInstance().font
        val viewport = pageViewport(screen)
        val found = currentMatches(screen)
        val title = panelTitle(live, live = true, pending = navigation.pending(nowMs()) == live, found)
        val count = found?.takeIf { it.searched(live) }?.label(live).orEmpty()
        return StorageLayout.headerSpace(panel, renderedScroll, viewport.top, viewport.bottom, font.width(title), font.width(count))
    }

    internal fun savedMatches(): StorageSearchMatches<StoragePage>? {
        val query = ContainerSearch.query
        if (query.isBlank()) return null
        val key = Triple(query, StorageStore.version, ContainerSearch.searchesLore)
        if (key != matchesKey) {
            matches = StorageSearchMatches.find(pages.mapValues { it.value.items }, ItemStack::isEmpty, ContainerSearch::matches)
            matchesKey = key
        }
        return matches
    }

    private fun currentMatches(screen: AbstractContainerScreen<*>): StorageSearchMatches<StoragePage>? {
        val cached = savedMatches() ?: return null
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

    private fun currentLayout(
        screen: AbstractContainerScreen<*>, found: StorageSearchMatches<StoragePage>?, opening: StoragePage?,
    ): StorageLayout.Layout {
        val menu = screen.menu as ChestMenu
        val live = livePage
        val openingMask = opening?.let { 1 shl StoragePage.all.indexOf(it) } ?: 0
        val known = if (live == null) (menuAvailability(menu) or openingMask).also { knownAvailable = it } else liveAvailability(live)
        val available = if (found == null) known else StoragePage.all.foldIndexed(0) { index, mask, page ->
            if (known and (1 shl index) != 0 && (page == live || !found.searched(page) || found.count(page) > 0)) mask or (1 shl index) else mask
        }
        val liveRows = if (live == null) 0 else (menu.rowCount - 1).coerceIn(1, StoredStoragePage.MAX_SIZE / 9)
        val columns = pageColumns(screen.width)
        val viewport = pageViewport(screen)
        val key = LayoutKey(screen.width, screen.height, viewport.top, columns, available, StorageStore.version, live, liveRows)
        if (key == layoutKey) return layout
        val shown = StoragePage.all.filterIndexed { index, _ -> available and (1 shl index) != 0 }
            .map { it to if (it == live) liveRows else pages[it]?.rows ?: PLACEHOLDER_ROWS }
        layout = StorageLayout.layout(shown, viewport.left, viewport.top, columns)
        layoutKey = key
        return layout
    }

    private fun menuAvailability(menu: ChestMenu): Int {
        var available = 0
        for (index in StoragePage.all.indices) {
            val page = StoragePage.all[index]
            val item = menu.slots.getOrNull(page.menuSlot)?.item ?: continue
            if (item.isEmpty) continue
            if (page.availableIn(item.hoverName.string)) available = available or (1 shl index) else StorageStore.forgetEmpty(page)
        }
        return available
    }

    private fun liveAvailability(live: StoragePage): Int {
        val known = if (knownAvailable != 0) knownAvailable
        else StoragePage.all.foldIndexed(0) { index, mask, page -> if (page in pages) mask or (1 shl index) else mask }
        return known or (1 shl StoragePage.all.indexOf(live))
    }

    private fun click(screen: AbstractContainerScreen<*>, x: Int, y: Int) {
        if (!pageViewport(screen).contains(x, y)) return
        val panel = layout.panels.firstOrNull { it.contains(x, y + renderedScroll) } ?: return
        val live = livePage
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val gameMode = client.gameMode ?: return
        if (!navigation.request(panel.page, live, !screen.menu.carried.isEmpty, nowMs())) return
        InputTweaks.onMenuRequested()
        if (live != null) {
            ClientFeedback.sendServerCommand(panel.page.command)
            return
        }
        gameMode.handleContainerInput(screen.menu.containerId, panel.page.menuSlot, 0, ContainerInput.PICKUP, player)
    }

    fun resetAvailability() {
        knownAvailable = 0
    }

    private fun reset() {
        rename = null
        overlayScreen = null
        livePage = null
        plainMenu = false
        resetAvailability()
        slotHomes.clear()
    }
}

internal object StorageOverlayTooltips {
    private val pageIconNames = listOf("Backpack", "Ender Chest", "Locked Page")

    fun isPageIcon(name: String): Boolean {
        val clean = stripFormatting(name)
        return pageIconNames.any { it in clean }
    }
}
