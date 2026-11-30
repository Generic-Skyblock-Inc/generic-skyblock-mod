package dev.gsm.features.general

import com.google.gson.JsonParser
import com.mojang.serialization.JsonOps
import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.overlay.StorageOverlay
import dev.gsm.features.overlay.StoragePage
import dev.gsm.features.overlay.StorageProfileSelector
import dev.gsm.features.overlay.StorageStore
import dev.gsm.features.overlay.StoredStoragePage
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.stripFormatting
import kotlinx.serialization.json.Json
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.HolderLookup
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException

internal object ContainerPreview : Feature(
    "container_preview", "container preview", "hover previews for backpacks, ender chest pages and compactors", Category.GENERAL,
) {
    private val logger = LoggerFactory.getLogger(ContainerPreview::class.java)
    private val storagePages = group("show") { toggle("storage_pages", "backpacks and ender chest pages", true) }
    private val compactors = group("show") { toggle("compactors", "personal compactors", true) }
    private val profiles = StorageProfileSelector()
    private val pages = HashMap<StoragePage, List<ItemStack>>()
    private val compactorContents = HashMap<String, List<ItemStack>>()
    private var profile: String? = null
    private var loadedKey: String? = null
    private var store: StorageStore? = null

    init {
        GsmMod.events.subscribe<ChatMessageEvent>(enabledCheck = { enabled }) { event ->
            if (!event.actionbar && GsmMod.skyBlock.onHypixel) profiles.chat(event.plain)?.let(::changeProfile)
        }
        listen<TabListUpdateEvent>(GsmMod.events) { event -> profiles.tab(event.lines)?.let(::changeProfile) }
        GsmMod.events.subscribe<WorldChangeEvent> { profiles.worldChanged() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        ScreenEvents.AFTER_INIT.register { client, screen, _, _ ->
            if (screen !is AbstractContainerScreen<*> || screen.menu !is ChestMenu) return@register
            val compactorUuid = if (ContainerPreviewLogic.isCompactorMenu(screen.title.string)) {
                client.player?.mainHandItem?.let(SkyBlockItemUtil::metadata)
                    ?.takeIf { ContainerPreviewLogic.isCompactor(it.id) }?.uuid
            } else null
            ScreenEvents.remove(screen).register {
                if (!enabled || !GsmMod.skyBlock.inSkyBlock) return@register
                if (compactorUuid != null) captureCompactor(screen, compactorUuid) else captureStorage(screen)
            }
        }
        listen<ContainerRenderEvent>(GsmMod.events, priority = -200, handler = ::render)
    }

    override fun onDisable() = reset()

    private fun render(event: ContainerRenderEvent) {
        if (StorageOverlay.hidesBackground(event.screen)) return
        val slot = (event.screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return
        if (!slot.hasItem()) return
        val items = previewFor(event.screen, slot.index, slot.container === Minecraft.getInstance().player?.inventory, slot.item)
            ?: return
        drawPreview(event.graphics, event.mouseX, event.mouseY, event.screen.width, event.screen.height, items)
    }

    private fun previewFor(screen: AbstractContainerScreen<*>, slotIndex: Int, playerSlot: Boolean, stack: ItemStack): List<ItemStack>? {
        val metadata = SkyBlockItemUtil.metadata(stack)
        if (compactors.value && ContainerPreviewLogic.isCompactor(metadata.id)) {
            return metadata.uuid?.let(compactorContents::get)
        }
        if (!storagePages.value || playerSlot || !StoragePage.isStorageMenu(screen.title.string)) return null
        val page = StoragePage.all.firstOrNull { it.menuSlot == slotIndex } ?: return null
        if (!ensureLoaded()) return null
        return pages[page]
    }

    private fun drawPreview(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, width: Int, height: Int, items: List<ItemStack>) {
        val rows = ContainerPreviewLogic.rows(items.size)
        val panelWidth = COLUMNS * CELL + PADDING * 2
        val panelHeight = rows * CELL + PADDING * 2
        val (x, y) = ContainerPreviewLogic.place(mouseX, mouseY, panelWidth, panelHeight, width, height)
        graphics.nextStratum()
        graphics.fill(x, y, x + panelWidth, y + panelHeight, BACKGROUND)
        graphics.outline(x, y, panelWidth, panelHeight, BORDER)
        val font = Minecraft.getInstance().font
        for ((index, stack) in items.withIndex()) {
            if (stack.isEmpty) continue
            val itemX = x + PADDING + index % COLUMNS * CELL + 1
            val itemY = y + PADDING + index / COLUMNS * CELL + 1
            graphics.item(stack, itemX, itemY)
            graphics.itemDecorations(font, stack, itemX, itemY)
        }
    }

    private fun captureStorage(screen: AbstractContainerScreen<*>) {
        if (!storagePages.value) return
        val page = StoragePage.fromTitle(screen.title.string) ?: return
        val menu = screen.menu as ChestMenu
        val size = (menu.rowCount * 9 - StoragePage.NAVIGATION_SLOTS).coerceAtMost(StoredStoragePage.MAX_SIZE)
        if (size <= 0 || (0 until menu.rowCount * 9).all { menu.slots[it].item.isEmpty }) return
        if (!ensureLoaded()) return
        val ops = registryOps() ?: return
        val stacks = (0 until size).map { menu.slots[StoragePage.NAVIGATION_SLOTS + it].item.copy() }
        pages[page] = stacks
        val encoded = buildMap {
            for ((index, stack) in stacks.withIndex()) {
                if (stack.isEmpty) continue
                ItemStack.CODEC.encodeStart(ops, stack)
                    .resultOrPartial { logger.warn("Could not encode slot {} of {}: {}", index, page.label, it) }
                    .ifPresent { put(index, Json.parseToJsonElement(it.toString())) }
            }
        }
        if (encoded.isEmpty() && stacks.any { !it.isEmpty }) return
        try {
            store?.save(page, StoredStoragePage(screen.title.string, size, encoded))
        } catch (error: IOException) {
            logger.warn("Could not save {}", page.label, error)
        }
    }

    private fun captureCompactor(screen: AbstractContainerScreen<*>, uuid: String) {
        if (!compactors.value) return
        val menu = screen.menu as ChestMenu
        val items = (0 until menu.rowCount * 9).map { menu.slots[it].item }
            .filter { !it.isEmpty && SkyBlockItemUtil.metadata(it).id != null }
            .map(ItemStack::copy)
        compactorContents[uuid] = items
    }

    private fun changeProfile(name: String) {
        if (profile == name) return
        profile = name
        loadedKey = null
        store = null
        pages.clear()
    }

    private fun ensureLoaded(): Boolean {
        val name = profile ?: return false
        val uuid = Minecraft.getInstance().player?.uuid ?: return false
        val key = "$uuid/$name"
        if (loadedKey == key) return true
        val ops = registryOps() ?: return false
        val (next, loaded) = try {
            val directory = with(GsmPaths.default) { resolveDir(storageDir) }.resolve(uuid.toString()).resolve(name)
            val target = StorageStore(directory)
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
            pages[page] = items
        }
        store = next
        loadedKey = key
        return true
    }

    private fun registryOps() =
        Minecraft.getInstance().connection?.registryAccess()?.let { (it as HolderLookup.Provider).createSerializationContext(JsonOps.INSTANCE) }

    private fun reset() {
        profile = null
        loadedKey = null
        store = null
        pages.clear()
        compactorContents.clear()
    }

    private const val COLUMNS = ContainerPreviewLogic.COLUMNS
    private const val CELL = 18
    private const val PADDING = 4
    private const val BACKGROUND = 0xF0100010.toInt()
    private const val BORDER = 0xFF5000FF.toInt()
}

internal object ContainerPreviewLogic {
    const val COLUMNS = 9
    private const val MOUSE_GAP = 8
    private val compactorTitle = Regex("""^Personal Compactor \d+$""")

    fun isCompactor(id: String?): Boolean = id != null && id.startsWith("PERSONAL_COMPACTOR_")

    fun isCompactorMenu(title: String): Boolean = compactorTitle.matches(stripFormatting(title).trim())

    fun rows(itemCount: Int): Int = ((itemCount + COLUMNS - 1) / COLUMNS).coerceAtLeast(1)

    fun place(mouseX: Int, mouseY: Int, width: Int, height: Int, screenWidth: Int, screenHeight: Int): Pair<Int, Int> {
        val left = mouseX - MOUSE_GAP - width
        val x = if (left >= 0) left else (mouseX + MOUSE_GAP).coerceAtMost((screenWidth - width).coerceAtLeast(0))
        val y = (mouseY - height / 2).coerceIn(0, (screenHeight - height).coerceAtLeast(0))
        return x to y
    }
}
