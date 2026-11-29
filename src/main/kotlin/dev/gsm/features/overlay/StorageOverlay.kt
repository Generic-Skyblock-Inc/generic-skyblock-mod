package dev.gsm.features.overlay

import com.google.gson.JsonParser
import com.mojang.blaze3d.platform.InputConstants
import com.mojang.serialization.JsonOps
import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.ui.skija.UiTheme
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.HolderLookup
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.ContainerInput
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
    private const val SCROLL_STEP = 24
    private const val VANILLA_LABEL = "vanilla view"
    private const val PLACEHOLDER_ROWS = 1

    private val maxColumns = slider("columns", "Max pages per row", 4.0, 1.0..8.0)

    private class CachedPage(val stored: StoredStoragePage, val items: List<ItemStack>)

    private class LayoutKey(val width: Int, val height: Int, val columns: Int, val available: Int, val version: Int) {
        fun matches(other: LayoutKey?) = other != null && width == other.width && height == other.height &&
            columns == other.columns && available == other.available && version == other.version
    }

    private val logger = LoggerFactory.getLogger(StorageOverlay::class.java)
    private val pages = HashMap<StoragePage, CachedPage>()
    private val profiles = StorageProfileSelector()
    private var profile: String? = null
    private var loadedKey: String? = null
    private var store: StorageStore? = null
    private var cacheVersion = 0
    private var overlayScreen: AbstractContainerScreen<*>? = null
    private var dismissedScreen: AbstractContainerScreen<*>? = null
    private var scroll = 0
    private var layoutKey: LayoutKey? = null
    private var layout = StorageLayout.Layout(emptyList(), 0)

    init {
        action("clear_cache", "Clear cached storage") { clearProfileCache() }.describedAs("for the current profile")
        GsmMod.events.subscribe<ChatMessageEvent>(enabledCheck = { enabled }) { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let(::changeProfile)
        }
        listen<TabListUpdateEvent>(GsmMod.events) { event -> profiles.tab(event.lines)?.let(::changeProfile) }
        GsmMod.events.subscribe<WorldChangeEvent> { profiles.worldChanged() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && screen.menu is ChestMenu) bind(screen)
        }
    }

    override fun onDisable() {
        overlayScreen = null
    }

    @JvmStatic
    fun hidesBackground(screen: AbstractContainerScreen<*>): Boolean =
        showsStorage(screen) || ContainerOverlays.covering(screen) != null

    @JvmStatic
    fun renderOverlay(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int): Boolean {
        if (showsStorage(screen)) {
            draw(screen, graphics, mouseX, mouseY)
            return true
        }
        val overlay = ContainerOverlays.covering(screen) ?: return false
        overlay.draw(screen, graphics, mouseX, mouseY)
        return true
    }

    private fun showsStorage(screen: AbstractContainerScreen<*>): Boolean = enabled && screen === overlayScreen

    private fun bind(screen: AbstractContainerScreen<*>) {
        val title = screen.title.string
        if (screen !== dismissedScreen && StoragePage.isStorageMenu(title) && enabled && GsmMod.skyBlock.inSkyBlock &&
            ensureLoaded()
        ) {
            if (overlayScreen !== screen) scroll = 0
            overlayScreen = screen
            ScreenMouseEvents.allowMouseClick(screen).register { _, event ->
                if (!showsStorage(screen)) return@register true
                if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) click(screen, event.x().roundToInt(), event.y().roundToInt())
                false
            }
            ScreenMouseEvents.allowMouseRelease(screen).register { _, _ -> !showsStorage(screen) }
            ScreenMouseEvents.allowMouseDrag(screen).register { _, _, _, _ -> !showsStorage(screen) }
            ScreenMouseEvents.allowMouseScroll(screen).register { _, _, _, _, vertical ->
                if (!showsStorage(screen)) return@register true
                scroll -= (vertical * SCROLL_STEP).roundToInt()
                false
            }
        }
        ScreenEvents.remove(screen).register {
            if (overlayScreen === screen) overlayScreen = null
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
        graphics.text(font, "click a page to open it", MARGIN + font.width("Storage") + 8, 7, UiTheme.muted, false)
        val buttonWidth = font.width(VANILLA_LABEL) + 10
        val buttonX = width - MARGIN - buttonWidth
        val buttonHovered = mouseX in buttonX until buttonX + buttonWidth && mouseY in 4 until TOP_BAR - 4
        graphics.fill(buttonX, 4, buttonX + buttonWidth, TOP_BAR - 4, if (buttonHovered) UiTheme.hover else UiTheme.raised)
        graphics.text(font, VANILLA_LABEL, buttonX + 5, 7, if (buttonHovered) UiTheme.text else UiTheme.secondary, false)

        val current = currentLayout(screen)
        val viewportTop = TOP_BAR + 4
        val viewportBottom = height - 4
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
                drawPanel(graphics, panel, pages[panel.page], panelHovered, mouseX, contentMouseY)?.let { hovered = it }
            }
        } finally {
            pose.popMatrix()
            graphics.disableScissor()
        }
        if (current.panels.isEmpty()) {
            graphics.centeredText(font, "no storage pages found", width / 2, height / 2, UiTheme.muted)
        }
        hovered?.let { graphics.setTooltipForNextFrame(font, it, mouseX, mouseY) }
    }

    private fun drawPanel(
        graphics: GuiGraphicsExtractor, panel: StorageLayout.Panel, cached: CachedPage?, hovered: Boolean, mouseX: Int, mouseY: Int,
    ): ItemStack? {
        val font = Minecraft.getInstance().font
        val right = panel.x + StorageLayout.PANEL_WIDTH
        val bottom = panel.y + panel.height
        graphics.fill(panel.x, panel.y, right, bottom, UiTheme.panel)
        graphics.outline(panel.x, panel.y, StorageLayout.PANEL_WIDTH, panel.height, if (hovered) UiTheme.accent else UiTheme.outline)
        graphics.text(font, panel.page.label, panel.x + StorageLayout.PADDING, panel.y + 2, if (hovered) UiTheme.text else UiTheme.secondary, false)
        val gridRight = panel.gridX + 9 * StorageLayout.CELL
        val gridBottom = panel.gridY + panel.rows * StorageLayout.CELL
        graphics.fill(panel.gridX, panel.gridY, gridRight, gridBottom, UiTheme.input)
        if (cached == null) {
            graphics.centeredText(font, "not cached, click to load", (panel.gridX + gridRight) / 2, panel.gridY + 5, UiTheme.muted)
            return null
        }
        for (row in 1 until panel.rows) {
            val y = panel.gridY + row * StorageLayout.CELL
            graphics.fill(panel.gridX, y, gridRight, y + 1, UiTheme.divider)
        }
        for (column in 1 until 9) {
            val x = panel.gridX + column * StorageLayout.CELL
            graphics.fill(x, panel.gridY, x + 1, gridBottom, UiTheme.divider)
        }
        for (index in cached.items.indices) {
            val stack = cached.items[index]
            if (stack.isEmpty) continue
            val x = panel.gridX + index % 9 * StorageLayout.CELL + 1
            val y = panel.gridY + index / 9 * StorageLayout.CELL + 1
            graphics.item(stack, x, y)
            graphics.itemDecorations(font, stack, x, y)
        }
        if (!hovered) return null
        val slot = panel.slotAt(mouseX, mouseY) ?: return null
        return cached.items.getOrNull(slot)?.takeUnless(ItemStack::isEmpty)
    }

    private fun currentLayout(screen: AbstractContainerScreen<*>): StorageLayout.Layout {
        val menu = screen.menu as ChestMenu
        var available = 0
        for (index in StoragePage.all.indices) {
            val page = StoragePage.all[index]
            val item = menu.slots.getOrNull(page.menuSlot)?.item ?: continue
            if (!item.isEmpty && page.availableIn(item.hoverName.string)) available = available or (1 shl index)
        }
        val columns = StorageLayout.columns(screen.width - 2 * MARGIN, maxColumns.value.roundToInt())
        val key = LayoutKey(screen.width, screen.height, columns, available, cacheVersion)
        if (key.matches(layoutKey)) return layout
        val shown = StoragePage.all.filterIndexed { index, _ -> available and (1 shl index) != 0 }
            .map { it to (pages[it]?.stored?.rows ?: PLACEHOLDER_ROWS) }
        val gridWidth = columns * (StorageLayout.PANEL_WIDTH + StorageLayout.GAP) - StorageLayout.GAP
        layout = StorageLayout.layout(shown, (screen.width - gridWidth) / 2, TOP_BAR + 4, columns)
        layoutKey = key
        return layout
    }

    private fun click(screen: AbstractContainerScreen<*>, x: Int, y: Int) {
        val font = Minecraft.getInstance().font
        val buttonWidth = font.width(VANILLA_LABEL) + 10
        if (y in 4 until TOP_BAR - 4 && x in screen.width - MARGIN - buttonWidth until screen.width - MARGIN) {
            overlayScreen = null
            dismissedScreen = screen
            return
        }
        if (y < TOP_BAR + 4 || y >= screen.height - 4) return
        val panel = layout.panels.firstOrNull { it.contains(x, y + scroll) } ?: return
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
        cacheVersion++
    }
}
