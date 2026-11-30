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
import dev.gsm.util.ContainerPanelBounds
import dev.gsm.util.occupiedOverlayBounds
import dev.gsm.util.placeUnoccupiedPanel
import dev.gsm.util.stripFormatting
import kotlinx.serialization.json.Json
import net.fabricmc.fabric.api.client.rendering.v1.ClientTooltipComponentCallback
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipPositioner
import net.minecraft.client.gui.screens.inventory.tooltip.DefaultTooltipPositioner
import net.minecraft.core.HolderLookup
import net.minecraft.core.component.DataComponents
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.tooltip.TooltipComponent
import net.minecraft.world.item.ItemStack
import org.joml.Vector2i
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.Optional
import kotlin.math.ceil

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
        ClientTooltipComponentCallback.EVENT.register { it as? PreviewTooltip }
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
        if (!slot.isActive || !slot.hasItem()) return
        val occupied = occupiedOverlayBounds(event.screen)
        if (occupied.any { it.contains(event.mouseX, event.mouseY) }) return
        val items = previewFor(event.screen, slot.index, slot.container === Minecraft.getInstance().player?.inventory, slot.item)
            ?: return
        val font = Minecraft.getInstance().font
        val panelWidth = COLUMNS * CELL + PADDING * 2
        val panelHeight = ContainerPreviewLogic.rows(items.size) * CELL + PADDING * 2
        val screen = event.screen
        val components = mutableListOf<ClientTooltipComponent>()
        val image = slot.item.tooltipImage.map(ClientTooltipComponent::create).orElse(null)
        if (screen.menu.carried.isEmpty || image?.showTooltipWithItemInHand() == true) {
            val textWidth = (screen.width - 2 * TIP_PADDING).coerceAtLeast(1)
            for (line in Screen.getTooltipFromItem(Minecraft.getInstance(), slot.item)) {
                font.split(line, textWidth).mapTo(components) { ClientTooltipComponent.create(it) }
            }
            if (image != null) components.add(minOf(1, components.size), image)
        }
        if (components.isEmpty()) {
            val scale = minOf(1f, screen.width.toFloat() / panelWidth, screen.height.toFloat() / panelHeight)
            val width = ceil(panelWidth * scale).toInt()
            val height = ceil(panelHeight * scale).toInt()
            val (x, y) = ContainerPreviewLogic.place(event.mouseX, event.mouseY, width, height, screen.width, screen.height)
            val bounds = placeUnoccupiedPanel(ContainerPanelBounds(x, y, width, height),
                ContainerPanelBounds(0, 0, screen.width, screen.height), occupied) ?: return
            drawPreview(event.graphics, bounds.x, bounds.y, scale, panelWidth, panelHeight, items)
            return
        }
        val textWidth = components.maxOf { it.getWidth(font) }
        val textHeight = components.sumOf { it.getHeight(font) } - if (components.size == 1) 2 else 0
        val default = DefaultTooltipPositioner.INSTANCE.positionTooltip(screen.width, screen.height, event.mouseX, event.mouseY, textWidth, textHeight)
        val tip = ContainerPanelBounds(default.x() - TIP_PADDING, default.y() - TIP_PADDING, textWidth + 2 * TIP_PADDING, textHeight + 2 * TIP_PADDING)
        val placement = ContainerPreviewLogic.placeTogether(event.mouseX, event.mouseY, panelWidth, panelHeight, tip, screen.width, screen.height, occupied) ?: return
        val tooltip = PreviewTooltip(components, placement, items, panelWidth, panelHeight, textWidth, textHeight)
        val positioner = ClientTooltipPositioner { _, _, _, _, _, _ -> Vector2i(placement.tooltip.x + TIP_PADDING, placement.tooltip.y + TIP_PADDING) }
        event.graphics.setTooltipForNextFrame(font, emptyList(), Optional.of(tooltip), positioner, event.mouseX, event.mouseY,
            false, slot.item.get(DataComponents.TOOLTIP_STYLE))
    }

    private class PreviewTooltip(
        val components: List<ClientTooltipComponent>, val placement: ContainerPreviewLogic.Placement,
        val items: List<ItemStack>, val panelWidth: Int, val panelHeight: Int, val textWidth: Int, val textHeight: Int,
    ) : TooltipComponent, ClientTooltipComponent {
        override fun getWidth(font: Font) = placement.tooltip.width - 2 * TIP_PADDING
        override fun getHeight(font: Font) = placement.tooltip.height - 2 * TIP_PADDING + 2

        override fun extractImage(font: Font, x: Int, y: Int, width: Int, height: Int, graphics: GuiGraphicsExtractor) {
            drawPreview(graphics, placement.preview.x, placement.preview.y, placement.scale, panelWidth, panelHeight, items)
            val pose = graphics.pose()
            pose.pushMatrix()
            try {
                pose.translate(x.toFloat(), y.toFloat())
                pose.scale(placement.scale)
                var top = 0
                for ((index, component) in components.withIndex()) {
                    component.extractText(graphics, font, 0, top)
                    component.extractImage(font, 0, top, textWidth, textHeight, graphics)
                    top += component.getHeight(font) + if (index == 0) 2 else 0
                }
            } finally {
                pose.popMatrix()
            }
        }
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

    private fun drawPreview(
        graphics: GuiGraphicsExtractor, x: Int, y: Int, scale: Float, width: Int, height: Int, items: List<ItemStack>,
    ) {
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(x.toFloat(), y.toFloat())
            pose.scale(scale)
            graphics.fill(0, 0, width, height, BACKGROUND)
            graphics.outline(0, 0, width, height, BORDER)
            val font = Minecraft.getInstance().font
            for ((index, stack) in items.withIndex()) {
                if (stack.isEmpty) continue
                val x = PADDING + index % COLUMNS * CELL + 1
                val y = PADDING + index / COLUMNS * CELL + 1
                graphics.item(stack, x, y)
                graphics.itemDecorations(font, stack, x, y)
            }
        } finally {
            pose.popMatrix()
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
    private const val TIP_PADDING = ContainerPreviewLogic.TIP_PADDING
    private const val BACKGROUND = 0xF0100010.toInt()
    private const val BORDER = 0xFF5000FF.toInt()
}

internal object ContainerPreviewLogic {
    const val COLUMNS = 9
    const val TIP_PADDING = 4
    private const val MOUSE_GAP = 8
    private val compactorTitle = Regex("""^Personal Compactor \d+$""")

    fun isCompactor(id: String?): Boolean = id != null && id.startsWith("PERSONAL_COMPACTOR_")

    fun isCompactorMenu(title: String): Boolean = compactorTitle.matches(stripFormatting(title).trim())

    fun rows(itemCount: Int): Int = ((itemCount + COLUMNS - 1) / COLUMNS).coerceAtLeast(1)

    data class Placement(val preview: ContainerPanelBounds, val tooltip: ContainerPanelBounds, val scale: Float)

    fun placeTogether(
        mouseX: Int, mouseY: Int, width: Int, height: Int, tip: ContainerPanelBounds, screenWidth: Int, screenHeight: Int,
        occupied: List<ContainerPanelBounds> = emptyList(),
    ): Placement? {
        val pad = 2 * TIP_PADDING
        val tw = (tip.width - pad).coerceAtLeast(1)
        val th = (tip.height - pad).coerceAtLeast(1)
        val horizontal = minOf(1.0, (screenWidth - pad - MOUSE_GAP).toDouble() / (width + tw),
            screenHeight.toDouble() / height, (screenHeight - pad).toDouble() / th)
        val vertical = minOf(1.0, (screenHeight - pad - MOUSE_GAP).toDouble() / (height + th),
            screenWidth.toDouble() / width, (screenWidth - pad).toDouble() / tw)
        val scale = maxOf(horizontal, vertical)
        if (scale <= 0) return null
        val w = (width * scale).toInt().coerceAtLeast(1)
        val h = (height * scale).toInt().coerceAtLeast(1)
        val fittedScale = minOf(scale, w.toDouble() / width, h.toDouble() / height)
        val frame = tip.copy(width = ceil(tw * fittedScale).toInt() + pad, height = ceil(th * fittedScale).toInt() + pad)
        val (preferredX, preferredY) = place(mouseX, mouseY, w, h, screenWidth, screenHeight)
        val preview = ContainerPanelBounds(preferredX, preferredY, w, h)
        val x = frame.x.coerceIn(0, screenWidth - frame.width)
        val y = frame.y.coerceIn(0, screenHeight - frame.height)
        val pair = if (horizontal >= vertical) {
            val (panelX, tipX) = separate(preferredX, w, x, frame.width, screenWidth)
            Placement(preview.copy(x = panelX), frame.copy(x = tipX, y = y), fittedScale.toFloat())
        } else {
            val (panelY, tipY) = separate(preferredY, h, y, frame.height, screenHeight)
            Placement(preview.copy(y = panelY), frame.copy(x = x, y = tipY), fittedScale.toFloat())
        }
        if (occupied.none { it.intersects(pair.preview) || it.intersects(pair.tooltip) }) return pair
        val area = ContainerPanelBounds(0, 0, screenWidth, screenHeight)
        val tooltip = placeUnoccupiedPanel(pair.tooltip, area, occupied) ?: return null
        val panel = placeUnoccupiedPanel(pair.preview, area, occupied + tooltip)
        if (panel != null) return pair.copy(preview = panel, tooltip = tooltip)
        val first = placeUnoccupiedPanel(pair.preview, area, occupied) ?: return null
        val second = placeUnoccupiedPanel(pair.tooltip, area, occupied + first) ?: return null
        return pair.copy(preview = first, tooltip = second)
    }

    private fun separate(preview: Int, size: Int, tip: Int, tipSize: Int, extent: Int): Pair<Int, Int> {
        val first = tip >= size + MOUSE_GAP || tip + tipSize + MOUSE_GAP + size > extent && tip >= (extent - tipSize) / 2
        if (first) {
            val position = maxOf(tip, size + MOUSE_GAP)
            return minOf(preview, position - MOUSE_GAP - size) to position
        }
        val position = minOf(tip, extent - tipSize - MOUSE_GAP - size)
        return maxOf(preview, position + tipSize + MOUSE_GAP) to position
    }

    fun place(mouseX: Int, mouseY: Int, width: Int, height: Int, screenWidth: Int, screenHeight: Int): Pair<Int, Int> {
        val left = mouseX - MOUSE_GAP - width
        val x = if (left >= 0) left else (mouseX + MOUSE_GAP).coerceAtMost((screenWidth - width).coerceAtLeast(0))
        val y = (mouseY - height / 2).coerceIn(0, (screenHeight - height).coerceAtLeast(0))
        return x to y
    }
}
