package dev.gsm.features.overlay

import com.google.gson.JsonParser
import com.mojang.blaze3d.platform.InputConstants
import com.mojang.serialization.JsonOps
import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.render.ContainerSearch
import dev.gsm.features.render.ContainerSearchState
import dev.gsm.features.render.SearchFocus
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.mixin.SlotAccess
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.HolderLookup
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.io.IOException
import kotlin.math.roundToInt

internal object StorageOverlay : Feature(
    "storage_overlay", "Storage Overlay", "shows all cached ender chest pages and backpacks in /storage", Category.GENERAL,
) {
    private const val TOP_BAR = 22
    private const val MARGIN = 8
    private const val VANILLA_LABEL = "vanilla view"
    private const val HINT_LABEL = "click a page to open it"
    private const val INVENTORY_LABEL = "Inventory"
    private const val HIDDEN_SLOT = -100_000
    private const val PLACEHOLDER_ROWS = 1
    private const val SEARCH_WIDTH = 150
    private const val SEARCH_PRIORITY = 110
    private const val MATCH_FILL_ALPHA = 0x50
    private const val DIM_ALPHA = 0xB0

    private val maxColumns = slider("columns", "Max pages per row", 4.0, 1.0..8.0)
    private val scrollSpeed = group("scrolling") { slider("scroll_speed", "scroll speed", 24.0, 8.0..96.0) }
    private val invertScroll = group("scrolling") { toggle("invert_scroll", "invert scroll") }
    private val keepScroll = group("scrolling") { toggle("keep_scroll", "keep scroll position") }
    private val searchKey = group("search") { keybind("search_key", "search key (with ctrl)", "key.keyboard.f") }
    private val searchLore = group("search") { toggle("search_lore", "search item lore", true) }
    private val hideMenuTooltips = toggle("hide_menu_tooltips", "hide page tooltips in vanilla view")

    private class CachedPage(val stored: StoredStoragePage, val items: List<ItemStack>)

    private data class LayoutKey(
        val width: Int, val height: Int, val columns: Int, val available: Int, val version: Int, val live: StoragePage?, val liveRows: Int,
    )

    private class SlotHome(val x: Int, val y: Int)

    private val logger = LoggerFactory.getLogger(StorageOverlay::class.java)
    private val pages = HashMap<StoragePage, CachedPage>()
    private val profiles = StorageProfileSelector()
    private var profile: String? = null
    private var loadedKey: String? = null
    private var store: StorageStore? = null
    private var cacheVersion = 0
    private var overlayScreen: AbstractContainerScreen<*>? = null
    private var dismissedScreen: AbstractContainerScreen<*>? = null
    private var livePage: StoragePage? = null
    private var revealLive = false
    private var vanillaPress = false
    private var knownAvailable = 0
    private val slotHomes = HashMap<Slot, SlotHome>()
    private var scroll = 0
    private var layoutKey: LayoutKey? = null
    private var layout = StorageLayout.Layout(emptyList(), 0)
    private val search = ContainerSearchState(SearchFocus.containers) { listener, focused ->
        Minecraft.getInstance().onTextInputFocusChange(listener, focused)
    }
    private var matches: StorageSearchMatches<StoragePage>? = null
    private var matchesKey: Triple<String, Int, Boolean>? = null

    init {
        action("clear_cache", "Clear cached storage") { clearProfileCache() }.describedAs("for the current profile")
        GsmMod.events.subscribe<ChatMessageEvent>(enabledCheck = { enabled }) { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let(::changeProfile)
        }
        listen<TabListUpdateEvent>(GsmMod.events) { event -> profiles.tab(event.lines)?.let(::changeProfile) }
        listen<TooltipEvent>(GsmMod.events) { event -> if (hidesMenuTooltip(event.stack)) event.lines.clear() }
        GsmMod.events.subscribe<WorldChangeEvent> { profiles.worldChanged() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        GsmMod.events.subscribe<KeyPressEvent>(priority = SEARCH_PRIORITY, enabledCheck = { enabled }) { event ->
            val screen = overlayScreen ?: return@subscribe
            if (Minecraft.getInstance().gui.screen() === screen) search.handleKey(event, searchKey.value)
        }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && screen.menu is ChestMenu) bind(screen)
        }
    }

    override fun onDisable() {
        overlayScreen?.let(::restoreSlots)
        overlayScreen = null
        search.reset(keepQuery = false)
    }

    fun cachedItems(): List<ItemStack> = if (enabled && ensureLoaded()) pages.values.flatMap { it.items } else emptyList()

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
            ContainerSearch.drawOverOverlay(screen, graphics)
            return true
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

    private fun bind(screen: AbstractContainerScreen<*>) {
        val title = screen.title.string
        val page = StoragePage.fromTitle(title)
        if (screen !== dismissedScreen && (page != null || StoragePage.isStorageMenu(title)) && enabled && GsmMod.skyBlock.inSkyBlock &&
            ensureLoaded()
        ) {
            if (overlayScreen !== screen && page == null && !keepScroll.value) scroll = 0
            overlayScreen = screen
            livePage = page
            revealLive = page != null
            ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
                if (!showsStorage(screen)) return@register true
                if (ContainerSearch.claimClick(screen, event.x(), event.y())) {
                    vanillaPress = false
                    return@register false
                }
                vanillaPress = livePage != null && (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() != null
                if (vanillaPress) {
                    if (search.active) search.toggleFocus()
                    return@register true
                }
                if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) click(screen, event.x().roundToInt(), event.y().roundToInt())
                false
            }
            ScreenKeyboardEvents.allowCharType(screen).register { _, event ->
                if (!showsStorage(screen) || !search.active) return@register true
                if (event.isAllowedChatCharacter) search.appendText(event.codepointAsString())
                false
            }
            ScreenMouseEvents.allowMouseRelease(screen).register { _, _ -> !showsStorage(screen) || vanillaPress }
            ScreenMouseEvents.allowMouseDrag(screen).register { _, _, _, _ -> !showsStorage(screen) || vanillaPress }
            ScreenMouseEvents.allowMouseScroll(screen).register { _, _, _, _, vertical ->
                if (!showsStorage(screen)) return@register true
                val direction = if (invertScroll.value) -1 else 1
                scroll -= (vertical * scrollSpeed.value * direction).roundToInt()
                false
            }
        }
        ScreenEvents.remove(screen).register {
            if (overlayScreen === screen) {
                overlayScreen = null
                livePage = null
                vanillaPress = false
                slotHomes.clear()
                search.reset(keepQuery = true)
            }
            if (dismissedScreen === screen) dismissedScreen = null
            if (enabled && GsmMod.skyBlock.inSkyBlock) capture(screen)
        }
    }

    private fun draw(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val client = Minecraft.getInstance()
        val font = client.font
        val width = screen.width
        val height = screen.height
        graphics.fill(0, 0, width, height, UiTheme.scrim)
        graphics.fill(0, 0, width, TOP_BAR, UiTheme.panel)
        graphics.text(font, "Storage", MARGIN, 7, UiTheme.text, false)
        val hintX = MARGIN + font.width("Storage") + 8
        if (hintX + font.width(HINT_LABEL) + 6 < searchLeft(screen)) graphics.text(font, HINT_LABEL, hintX, 7, UiTheme.muted, false)
        val buttonWidth = font.width(VANILLA_LABEL) + 10
        val buttonX = width - MARGIN - buttonWidth
        val buttonHovered = mouseX in buttonX until buttonX + buttonWidth && mouseY in 4 until TOP_BAR - 4
        graphics.fill(buttonX, 4, buttonX + buttonWidth, TOP_BAR - 4, if (buttonHovered) UiTheme.hover else UiTheme.raised)
        graphics.text(font, VANILLA_LABEL, buttonX + 5, 7, if (buttonHovered) UiTheme.text else UiTheme.secondary, false)
        val found = currentMatches()
        drawSearch(graphics, searchLeft(screen), buttonX - 6, found?.total)

        val current = currentLayout(screen)
        val live = livePage
        val inventoryTop = inventoryTop(screen)
        val viewportTop = TOP_BAR + 4
        val viewportBottom = viewportBottom(screen)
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
        scroll = scroll.coerceIn(0, (current.contentHeight - (viewportBottom - viewportTop)).coerceAtLeast(0))
        var hovered: ItemStack? = null
        val mouseInView = mouseY in viewportTop until viewportBottom
        val contentMouseY = mouseY + scroll
        val pose = graphics.pose()
        graphics.enableScissor(0, viewportTop, width, viewportBottom)
        pose.pushMatrix()
        try {
            pose.translate(0f, -scroll.toFloat())
            for (panel in current.panels) {
                val y = panel.y - scroll
                if (y > viewportBottom || y + panel.height < viewportTop) continue
                val panelHovered = mouseInView && panel.contains(mouseX, contentMouseY)
                val cached = if (panel === livePanel) null else pages[panel.page]
                drawPanel(graphics, panel, cached, panel === livePanel, found, panelHovered, mouseX, contentMouseY)?.let { hovered = it }
            }
        } finally {
            pose.popMatrix()
            graphics.disableScissor()
        }
        if (current.panels.isEmpty()) {
            graphics.centeredText(font, "no storage pages found", width / 2, height / 2, UiTheme.muted)
        }
        if (live != null) {
            val inventoryLeft = (width - StorageLayout.PANEL_WIDTH) / 2
            drawInventoryPanel(graphics, inventoryLeft, inventoryTop)
            placeSlots(screen, livePanel, viewportTop, viewportBottom, inventoryLeft + StorageLayout.PADDING, inventoryTop + StorageLayout.HEADER)
        }
        hovered?.let { graphics.setTooltipForNextFrame(font, it, mouseX, mouseY) }
    }

    private fun inventoryTop(screen: AbstractContainerScreen<*>): Int = screen.height - 4 - StorageLayout.INVENTORY_HEIGHT

    private fun viewportBottom(screen: AbstractContainerScreen<*>): Int =
        if (livePage == null) screen.height - 4 else inventoryTop(screen) - StorageLayout.GAP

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
        graphics: GuiGraphicsExtractor, panel: StorageLayout.Panel, cached: CachedPage?, live: Boolean,
        found: StorageSearchMatches<StoragePage>?, hovered: Boolean, mouseX: Int, mouseY: Int,
    ): ItemStack? {
        val font = Minecraft.getInstance().font
        val right = panel.x + StorageLayout.PANEL_WIDTH
        val bottom = panel.y + panel.height
        graphics.fill(panel.x, panel.y, right, bottom, UiTheme.panel)
        graphics.outline(panel.x, panel.y, StorageLayout.PANEL_WIDTH, panel.height, if (hovered || live) UiTheme.accent else UiTheme.outline)
        graphics.text(font, panel.page.label, panel.x + StorageLayout.PADDING, panel.y + 2,
            if (hovered || live) UiTheme.text else UiTheme.secondary, false)
        if (found != null) {
            val count = found.count(panel.page)
            val label = count.toString()
            graphics.text(font, label, right - StorageLayout.PADDING - font.width(label), panel.y + 2,
                if (count > 0) UiTheme.accent else UiTheme.muted, false)
        }
        if (live) {
            drawGrid(graphics, panel.gridX, panel.gridY, panel.rows)
            return null
        }
        if (cached == null) {
            val gridRight = panel.gridX + 9 * StorageLayout.CELL
            graphics.fill(panel.gridX, panel.gridY, gridRight, panel.gridY + panel.rows * StorageLayout.CELL, UiTheme.input)
            graphics.centeredText(font, "not cached, click to load", (panel.gridX + gridRight) / 2, panel.gridY + 5, UiTheme.muted)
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

    private fun searchLeft(screen: AbstractContainerScreen<*>): Int {
        val font = Minecraft.getInstance().font
        return screen.width - MARGIN - (font.width(VANILLA_LABEL) + 10) - 6 - SEARCH_WIDTH
    }

    private fun drawSearch(graphics: GuiGraphicsExtractor, left: Int, right: Int, total: Int?) {
        val font = Minecraft.getInstance().font
        graphics.fill(left, 4, right, TOP_BAR - 4, if (search.active) UiTheme.accent else UiTheme.outline)
        graphics.fill(left + 1, 5, right - 1, TOP_BAR - 5, UiTheme.input)
        val badge = when {
            total != null -> if (total == 1) "1 match" else "$total matches"
            !search.active && searchKey.value.isNotEmpty() -> "ctrl+${InputUtil.displayName(searchKey.value).lowercase()}"
            else -> ""
        }
        val badgeLeft = right - 4 - font.width(badge)
        if (badge.isNotEmpty()) graphics.text(font, badge, badgeLeft, 7, UiTheme.muted, false)
        val prompt = search.query.isEmpty()
        val queryWidth = (badgeLeft - left - 10).coerceAtLeast(0)
        val visible = font.plainSubstrByWidth(if (prompt) "search storage" else search.query, queryWidth, search.active && !prompt)
        graphics.text(font, visible, left + 4, 7, if (prompt) UiTheme.muted else UiTheme.text, false)
        if (search.active) {
            val caret = left + 4 + if (prompt) 0 else font.width(visible) + 1
            graphics.fill(caret, 6, caret + 1, TOP_BAR - 6, UiTheme.accent)
        }
    }

    private fun currentMatches(): StorageSearchMatches<StoragePage>? {
        val query = search.query
        if (query.isBlank()) return null
        val key = Triple(query, cacheVersion, searchLore.value)
        if (key != matchesKey) {
            val includeLore = searchLore.value
            matches = StorageSearchMatches.find(pages.mapValues { it.value.items }, ItemStack::isEmpty) { stack ->
                val item = SkyBlockItemUtil.metadata(stack)
                search.matches(item.displayName, item.lore, item.rarity, includeLore)
            }
            matchesKey = key
        }
        return matches
    }

    private fun currentLayout(screen: AbstractContainerScreen<*>): StorageLayout.Layout {
        val menu = screen.menu as ChestMenu
        val live = livePage
        val available = if (live == null) menuAvailability(menu).also { knownAvailable = it } else liveAvailability(live)
        val liveRows = if (live == null) 0 else (menu.rowCount - 1).coerceIn(1, StoredStoragePage.MAX_SIZE / 9)
        val columns = StorageLayout.columns(screen.width - 2 * MARGIN, maxColumns.value.roundToInt())
        val key = LayoutKey(screen.width, screen.height, columns, available, cacheVersion, live, liveRows)
        if (key == layoutKey) return layout
        val shown = StoragePage.all.filterIndexed { index, _ -> available and (1 shl index) != 0 }
            .map { it to if (it == live) liveRows else pages[it]?.stored?.rows ?: PLACEHOLDER_ROWS }
        val gridWidth = columns * (StorageLayout.PANEL_WIDTH + StorageLayout.GAP) - StorageLayout.GAP
        layout = StorageLayout.layout(shown, (screen.width - gridWidth) / 2, TOP_BAR + 4, columns)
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
        val font = Minecraft.getInstance().font
        val buttonWidth = font.width(VANILLA_LABEL) + 10
        if (y in 4 until TOP_BAR - 4 && x in screen.width - MARGIN - buttonWidth until screen.width - MARGIN) {
            restoreSlots(screen)
            overlayScreen = null
            livePage = null
            dismissedScreen = screen
            search.reset(keepQuery = true)
            return
        }
        val searchLeft = searchLeft(screen)
        val onSearch = y in 4 until TOP_BAR - 4 && x in searchLeft until searchLeft + SEARCH_WIDTH
        if (onSearch != search.active) search.toggleFocus()
        if (onSearch) return
        if (y < TOP_BAR + 4 || y >= viewportBottom(screen)) return
        val panel = layout.panels.firstOrNull { it.contains(x, y + scroll) } ?: return
        val live = livePage
        if (live != null) {
            if (panel.page != live) ClientFeedback.sendServerCommand(panel.page.command)
            return
        }
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        client.gameMode?.handleContainerInput(screen.menu.containerId, panel.page.menuSlot, 0, ContainerInput.PICKUP, player)
    }

    private fun capture(screen: AbstractContainerScreen<*>) {
        val title = screen.title.string
        val page = StoragePage.fromTitle(title) ?: return
        val menu = screen.menu as? ChestMenu ?: return
        val size = (menu.rowCount * 9 - StoragePage.NAVIGATION_SLOTS).coerceAtMost(StoredStoragePage.MAX_SIZE)
        if (size <= 0 || (0 until menu.rowCount * 9).all { menu.slots[it].item.isEmpty }) return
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
        if (pages[page]?.stored == stored) return
        pages[page] = CachedPage(stored, stacks)
        cacheVersion++
        try {
            store?.save(page, stored)
        } catch (error: IOException) {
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
        val directory = FabricLoader.getInstance().configDir.resolve("gsm/storage").resolve(uuid.toString()).resolve(name)
        val next = StorageStore(directory)
        val loaded = try {
            next.load { page, error -> logger.warn("Could not read cached {}", page.label, error) }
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
            pages[page] = CachedPage(stored, items)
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
