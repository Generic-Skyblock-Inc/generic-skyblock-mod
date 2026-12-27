package dev.gsm.features.inventory

import com.google.gson.JsonElement as GsonElement
import com.google.gson.JsonParser
import com.mojang.blaze3d.platform.InputConstants
import com.mojang.serialization.JsonOps
import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.ClientFeedback
import dev.gsm.util.OVERLAY_CONTROLS_PHASE
import dev.gsm.util.OverlayPresses
import dev.gsm.util.nowMs
import dev.gsm.util.registerBefore
import dev.gsm.util.reserveOverlayBounds
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.fabric.api.event.Event
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.gui.screens.recipebook.RecipeBookComponent
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.core.HolderLookup
import net.minecraft.resources.Identifier
import net.minecraft.resources.RegistryOps
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.slf4j.LoggerFactory
import java.util.WeakHashMap
import kotlin.math.floor

@GsmFeature
internal object EquipmentSlots : Feature(
    "equipment_slots", "Equipment Slots", "shows your four skyblock equipment pieces beside your armor", Category.INVENTORY,
) {
    private const val TEXTURE_SIZE = 256
    private const val HIGHLIGHT_OFFSET = 4
    private const val HIGHLIGHT_SIZE = 24
    private const val COMMAND_COOLDOWN_MS = 400L

    private val slotSprite = Identifier.withDefaultNamespace("container/slot")
    private val slotHighlightBack = Identifier.withDefaultNamespace("container/slot_highlight_back")
    private val slotHighlightFront = Identifier.withDefaultNamespace("container/slot_highlight_front")
    private val logger = LoggerFactory.getLogger(EquipmentSlots::class.java)
    private val panes by lazy { Items.STAINED_GLASS_PANE.asList().toSet() }
    private val profiles = ProfileScoped.tracked("equipment slots") { uuid, profile ->
        ProfileEquipment(EquipmentSlotsStore(GsmPaths.default, uuid, profile).apply { load() })
    }
    private val layouts = WeakHashMap<InventoryScreen, EquipmentSlotsLogic.Layout>()
    private var lastCommandAt: Long? = null

    private class ProfileEquipment(private val store: EquipmentSlotsStore) : ProfileData {
        private var decodedRegistry: HolderLookup.Provider? = null
        private var cachedOps: RegistryOps<GsonElement>? = null
        private val stacks = mutableMapOf<EquipmentRealm, MutableList<ItemStack>>()

        fun items(realm: EquipmentRealm, registry: HolderLookup.Provider?): List<ItemStack> {
            val ops = opsFor(registry)
            if (ops != null && decodedRegistry !== registry) {
                decodedRegistry = registry
                decodeAll(ops)
            }
            return stacks[realm] ?: emptySlots()
        }

        fun record(realm: EquipmentRealm, observed: List<ItemStack>, registry: HolderLookup.Provider) {
            val ops = opsFor(registry) ?: return
            val current = items(realm, registry)
            if (current.indices.all { ItemStack.matches(current[it], observed[it]) }) return
            val copied = observed.mapTo(ArrayList(EquipmentSlotsLogic.SLOT_COUNT)) { it.copy() }
            stacks[realm] = copied
            val encoded = encode(copied, ops) ?: return
            store.update(realm, encoded)
        }

        override fun flush() = store.flush()

        private fun opsFor(registry: HolderLookup.Provider?): RegistryOps<GsonElement>? {
            if (registry == null) return null
            if (decodedRegistry === registry) cachedOps?.let { return it }
            return registry.createSerializationContext(JsonOps.INSTANCE).also { cachedOps = it }
        }

        private fun decodeAll(ops: RegistryOps<GsonElement>) {
            val saved = store.load()
            for (realm in EquipmentRealm.entries) {
                val list = MutableList(EquipmentSlotsLogic.SLOT_COUNT) { ItemStack.EMPTY }
                for ((index, element) in saved.forRealm(realm)) {
                    if (index !in 0 until EquipmentSlotsLogic.SLOT_COUNT) continue
                    ItemStack.CODEC.parse(ops, JsonParser.parseString(element.toString()))
                        .resultOrPartial { logger.warn("Could not decode equipment slot {}: {}", index, it) }
                        .ifPresent { list[index] = it }
                }
                stacks[realm] = list
            }
        }

        private fun encode(items: List<ItemStack>, ops: RegistryOps<GsonElement>): Map<Int, JsonElement>? {
            val encoded = buildMap {
                for ((index, stack) in items.withIndex()) {
                    if (stack.isEmpty) continue
                    ItemStack.CODEC.encodeStart(ops, stack)
                        .resultOrPartial { logger.warn("Could not encode equipment slot {}: {}", index, it) }
                        .ifPresent { put(index, Json.parseToJsonElement(it.toString())) }
                }
            }
            return if (encoded.isEmpty() && items.any { !it.isEmpty }) null else encoded
        }
    }

    init {
        listen<ContainerRenderEvent>(GsmMod.events, priority = 20, handler = ::onRender)
        GsmMod.events.subscribe<WorldChangeEvent> {
            layouts.clear()
            lastCommandAt = null
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            layouts.clear()
            lastCommandAt = null
        }
        ScreenEvents.AFTER_INIT.register { client, screen, _, _ ->
            when (screen) {
                is InventoryScreen -> bindInventory(screen)
                is AbstractContainerScreen<*> -> bindEquipmentMenu(client, screen)
            }
        }
    }

    override fun onDisable() {
        layouts.clear()
        lastCommandAt = null
    }

    private fun bindInventory(screen: InventoryScreen) {
        val presses = OverlayPresses()
        val later = listOf(Event.DEFAULT_PHASE)
        ScreenMouseEvents.allowMouseClick(screen).registerBefore(OVERLAY_CONTROLS_PHASE, later, ScreenMouseEvents.AllowMouseClick { _, event ->
            val layout = activeLayout(screen) ?: return@AllowMouseClick !presses.press(event.button(), false)
            val x = floor(event.x()).toInt()
            val y = floor(event.y()).toInt()
            val insidePanel = layout.panel.contains(x, y)
            if (insidePanel && event.button() == InputConstants.MOUSE_BUTTON_LEFT && screen.menu.carried.isEmpty && layout.slotAt(x, y) != null) {
                openEquipmentMenu()
            }
            !presses.press(event.button(), insidePanel)
        })
        ScreenMouseEvents.allowMouseRelease(screen).registerBefore(OVERLAY_CONTROLS_PHASE, later, ScreenMouseEvents.AllowMouseRelease { _, event ->
            !presses.release(event.button())
        })
        ScreenMouseEvents.allowMouseDrag(screen).registerBefore(OVERLAY_CONTROLS_PHASE, later, ScreenMouseEvents.AllowMouseDrag { _, event, _, _ ->
            !presses.owns(event.button())
        })
        ScreenEvents.remove(screen).register { layouts.remove(screen) }
    }

    private fun bindEquipmentMenu(client: Minecraft, screen: AbstractContainerScreen<*>) {
        val menu = screen.menu as? ChestMenu ?: return
        if (menu.rowCount < EquipmentSlotsLogic.MIN_MENU_ROWS || !EquipmentSlotsLogic.isEquipmentMenu(screen.title.string)) return
        ScreenEvents.remove(screen).register {
            if (enabled && GsmMod.skyBlock.inSkyBlock) captureEquipment(client, menu)
        }
    }

    private fun onRender(event: ContainerRenderEvent) {
        val screen = event.screen
        if (screen is InventoryScreen) {
            renderInventory(screen, event)
            return
        }
        val menu = screen.menu as? ChestMenu ?: return
        if (menu.rowCount >= EquipmentSlotsLogic.MIN_MENU_ROWS && EquipmentSlotsLogic.isEquipmentMenu(screen.title.string)) {
            captureEquipment(Minecraft.getInstance(), menu)
        }
    }

    private fun renderInventory(screen: InventoryScreen, event: ContainerRenderEvent) {
        layouts.remove(screen)
        if (!shown(screen)) return
        val access = screen as AbstractContainerScreenAccess
        val layout = EquipmentSlotsLogic.layout(
            access.`gsm$getLeftPos`(), access.`gsm$getTopPos`(), screen.width, screen.height, recipeBookOpen(screen),
        ) ?: return
        layouts[screen] = layout
        reserveOverlayBounds(screen, layout.panel)
        val client = Minecraft.getInstance()
        val realm = EquipmentSlotsLogic.realmFor(GsmMod.skyBlock.island)
        val items = realm?.let { profiles.current?.items(it, registryAccess(client)) } ?: emptySlots()
        val graphics = event.graphics
        val font = client.font
        drawFrame(graphics, layout.panel.x, layout.panel.y)
        val hovered = layout.slotAt(event.mouseX, event.mouseY)
        for (slot in layout.slots) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, slotSprite, slot.frameX, slot.frameY, EquipmentSlotsLogic.SLOT_STEP, EquipmentSlotsLogic.SLOT_STEP)
        }
        hovered?.let {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, slotHighlightBack, it.itemX - HIGHLIGHT_OFFSET, it.itemY - HIGHLIGHT_OFFSET, HIGHLIGHT_SIZE, HIGHLIGHT_SIZE)
        }
        for (slot in layout.slots) {
            val stack = items.getOrElse(slot.index) { ItemStack.EMPTY }
            if (stack.isEmpty) continue
            graphics.item(stack, slot.itemX, slot.itemY)
            graphics.itemDecorations(font, stack, slot.itemX, slot.itemY)
        }
        hovered?.let {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, slotHighlightFront, it.itemX - HIGHLIGHT_OFFSET, it.itemY - HIGHLIGHT_OFFSET, HIGHLIGHT_SIZE, HIGHLIGHT_SIZE)
            if (screen.menu.carried.isEmpty) {
                val stack = items.getOrElse(it.index) { ItemStack.EMPTY }
                if (!stack.isEmpty) graphics.setTooltipForNextFrame(font, stack, event.mouseX, event.mouseY)
            }
        }
    }

    private fun drawFrame(graphics: GuiGraphicsExtractor, x: Int, y: Int) {
        for (slice in EquipmentSlotsLogic.FRAME_SLICES) {
            graphics.blit(
                RenderPipelines.GUI_TEXTURED, AbstractContainerScreen.INVENTORY_LOCATION,
                x + slice.dx, y + slice.dy, slice.u.toFloat(), slice.v.toFloat(),
                slice.width, slice.height, TEXTURE_SIZE, TEXTURE_SIZE,
            )
        }
    }

    private fun captureEquipment(client: Minecraft, menu: ChestMenu) {
        if (!menu.carried.isEmpty) return
        val realm = EquipmentSlotsLogic.realmFor(GsmMod.skyBlock.island) ?: return
        val target = profiles.writableFor(GsmMod.skyBlock.tabLines) ?: return
        val registry = registryAccess(client) ?: return
        val chestSize = menu.rowCount * 9
        if (chestSize <= EquipmentSlotsLogic.MENU_SLOTS.last()) return
        if (EquipmentSlotsLogic.MENU_SLOTS.any { menu.slots[it].item.isEmpty }) return
        val observed = EquipmentSlotsLogic.MENU_SLOTS.map { index ->
            val stack = menu.slots[index].item
            val id = SkyBlockItemUtil.metadata(stack).id
            val empty = EquipmentSlotsLogic.isEmptyPlaceholder(stack.isEmpty, id, stack.item in panes, stack.hoverName.string)
            if (empty) ItemStack.EMPTY else stack
        }
        target.record(realm, observed, registry)
    }

    private fun activeLayout(screen: InventoryScreen): EquipmentSlotsLogic.Layout? =
        layouts[screen]?.takeIf { shown(screen) }

    private fun shown(screen: InventoryScreen): Boolean =
        enabled && GsmMod.skyBlock.inSkyBlock && !StorageOverlay.hidesBackground(screen) &&
            Minecraft.getInstance().gui.screen() === screen

    private fun recipeBookOpen(screen: InventoryScreen): Boolean =
        screen.children().any { it is RecipeBookComponent<*> && it.isVisible }

    private fun openEquipmentMenu() {
        val now = nowMs()
        if (lastCommandAt?.let { now - it < COMMAND_COOLDOWN_MS } == true) return
        lastCommandAt = now
        ClientFeedback.sendServerCommand(EquipmentSlotsLogic.COMMAND)
    }

    private fun registryAccess(client: Minecraft): HolderLookup.Provider? = client.connection?.registryAccess()

    private fun emptySlots(): List<ItemStack> = List(EquipmentSlotsLogic.SLOT_COUNT) { ItemStack.EMPTY }
}
