package dev.gsm.features.inventory

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.JsonFiles
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.highlightSlot
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.Slot
import org.joml.Vector2f
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

@GsmFeature
internal object SlotBinding : Feature("slot_binding", "Slot Binding", "shift click swaps bound slots with the hotbar", Category.INVENTORY) {
    private val bindKey = keybind("bind_key", "Bind Key").describedAs("press on an inventory slot then on a hotbar slot")
    private val boundColor = color("bound_color", "Bound Color", 0xFF55FF55.toInt())
    private val swapKey = group("Hotbar Swap") {
        keybind("swap_key", "Swap Key").describedAs("swaps the hovered slot with the hotbar slot below it")
    }
    private val lastColumnSlot = group("Hotbar Swap") {
        slider("last_column_slot", "Hotbar Slot for the Last Column", DEFAULT_LAST_COLUMN_SLOT, 1.0..8.0, visibleWhen = { swapKey.value.isNotEmpty() })
    }
    private val store by lazy { SlotBindingStore(with(GsmPaths.default) { resolveFile(slotBindingsFile) }) }
    private val logger = LoggerFactory.getLogger(SlotBinding::class.java)
    private var loaded = false
    private var pending: Int? = null

    init {
        listen<KeyPressEvent>(GsmMod.events, priority = 50) { event ->
            if (!event.consumed && handleKey(event)) event.consume()
        }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events) { event ->
            if (event.screen !is InventoryScreen) return@listen
            val inventory = Minecraft.getInstance().player?.inventory ?: return@listen
            val bindings = store.bindings
            val hovered = (event.screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`()?.inventoryIndex(inventory)
            val partners = hovered?.let { SlotBindingLogic.partners(it, bindings) }.orEmpty()
            for (slot in event.screen.menu.slots) {
                val index = slot.inventoryIndex(inventory) ?: continue
                when {
                    index == pending -> event.highlightSlot(slot, PENDING_COLOR, fillAlpha = STRONG_ALPHA)
                    index in partners -> event.highlightSlot(slot, boundColor.value, fillAlpha = STRONG_ALPHA)
                    index in bindings || index in bindings.values -> event.highlightSlot(slot, boundColor.value, fillAlpha = FAINT_ALPHA)
                }
            }
        }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            if (event.screen !is InventoryScreen) return@listen
            val inventory = Minecraft.getInstance().player?.inventory ?: return@listen
            val bindings = store.bindings
            drawArrow(event, inventory, bindings)
            if (bindings.isEmpty()) return@listen
            val color = boundColor.value or OPAQUE
            for (slot in event.screen.menu.slots) {
                if (!slot.isActive) continue
                val index = slot.inventoryIndex(inventory) ?: continue
                val hotbar = bindings[index] ?: continue
                drawFittedSlotBadge(
                    event.graphics, slotScreenX(event.screen, slot), slotScreenY(event.screen, slot),
                    (hotbar + 1).toString(), color, BADGE_SCALE, topLeft = true,
                )
            }
        }
        ScreenEvents.AFTER_INIT.register { client, screen, _, _ ->
            pending = null
            if (screen !is InventoryScreen) return@register
            ScreenMouseEvents.allowMouseClick(screen).register { _, click ->
                if (!enabled || !GsmMod.skyBlock.inSkyBlock || click.button() != InputConstants.MOUSE_BUTTON_LEFT || !click.hasShiftDown()) return@register true
                val player = client.player ?: return@register true
                if (!screen.menu.carried.isEmpty) return@register true
                val index = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`()?.inventoryIndex(player.inventory)
                    ?: return@register true
                val swap = SlotBindingLogic.swapFor(index, store.bindings) ?: return@register true
                !swap(screen, swap)
            }
        }
    }

    override fun onEnable() {
        loaded = try {
            store.load()
            true
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read slot bindings", error)
            false
        }
    }

    override fun onDisable() {
        pending = null
    }

    private fun drawArrow(event: ContainerRenderEvent, inventory: Inventory, bindings: Map<Int, Int>) {
        val slots = event.screen.menu.slots
        val hovered = (event.screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`()
        val hoveredIndex = hovered?.inventoryIndex(inventory)
        val first = pending
        if (first != null) {
            if (hoveredIndex == first) return
            val from = slots.firstOrNull { it.inventoryIndex(inventory) == first } ?: return
            val target = hovered?.takeIf { hoveredIndex != null && SlotBindingLogic.pair(first, hoveredIndex) != null }
            val arrow = if (target != null) SlotArrow.between(event.center(from), event.center(target))
            else SlotArrow.toCursor(event.center(from), event.mouseX.toFloat(), event.mouseY.toFloat())
            arrow?.draw(event.graphics, PENDING_COLOR)
            return
        }
        if (hovered == null || hoveredIndex == null || !Minecraft.getInstance().hasShiftDown()) return
        val swap = SlotBindingLogic.swapFor(hoveredIndex, bindings) ?: return
        val partner = if (hoveredIndex == swap.inventory) swap.hotbar else swap.inventory
        val target = slots.firstOrNull { it.inventoryIndex(inventory) == partner } ?: return
        SlotArrow.between(event.center(hovered), event.center(target))?.draw(event.graphics, boundColor.value or OPAQUE)
    }

    private fun ContainerRenderEvent.center(slot: Slot) =
        Vector2f(slotScreenX(screen, slot) + SLOT_CENTER, slotScreenY(screen, slot) + SLOT_CENTER)

    private fun handleKey(event: KeyPressEvent): Boolean {
        val client = Minecraft.getInstance()
        val screen = client.gui.screen() as? InventoryScreen ?: return false
        val bind = InputUtil.matchesKey(bindKey.value, event.key)
        val swap = InputUtil.matchesKey(swapKey.value, event.key)
        if (!bind && !swap || ContainerSearch.screenTakesText()) return false
        val player = client.player ?: return false
        val index = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`()?.inventoryIndex(player.inventory) ?: return false
        if (bind) {
            bindAt(index)
            return true
        }
        if (!screen.menu.carried.isEmpty) return false
        val hotbar = SlotBindingLogic.columnHotbar(index, lastColumnSlot.value.toInt() - 1) ?: return false
        return swap(screen, SlotBindingLogic.Swap(index, hotbar))
    }

    private fun bindAt(index: Int) {
        if (!loaded) {
            ClientFeedback.sendActionbar("could not read slot bindings")
            return
        }
        val first = pending
        if (first == null) {
            if (SlotBindingLogic.isInventory(index) && index in store.bindings) {
                save { store.unbind(index) }
                ClientFeedback.sendActionbar("slot unbound")
            } else {
                pending = index
                ClientFeedback.sendActionbar(if (SlotBindingLogic.isHotbar(index)) "now press on an inventory slot" else "now press on a hotbar slot")
            }
            return
        }
        pending = null
        val pair = SlotBindingLogic.pair(first, index)
        if (pair == null) {
            ClientFeedback.sendActionbar("bind an inventory slot to a hotbar slot")
            return
        }
        save { store.bind(pair.inventory, pair.hotbar) }
        ClientFeedback.sendActionbar("bound to hotbar slot ${pair.hotbar + 1}")
    }

    private fun save(change: () -> Unit) {
        try {
            change()
        } catch (error: IOException) {
            logger.warn("Could not save slot bindings", error)
            ClientFeedback.sendActionbar("could not save slot bindings")
        }
    }

    internal fun isBoundSwap(screen: AbstractContainerScreen<*>?, slot: Slot?, button: Int): Boolean {
        if (!enabled || screen !is InventoryScreen || slot == null || !SlotBindingLogic.isHotbar(button)) return false
        val inventory = Minecraft.getInstance().player?.inventory ?: return false
        val index = slot.inventoryIndex(inventory) ?: return false
        return store.bindings[index] == button
    }

    private fun swap(screen: InventoryScreen, swap: SlotBindingLogic.Swap): Boolean {
        val client = Minecraft.getInstance()
        val player = client.player ?: return false
        val gameMode = client.gameMode ?: return false
        val slot = screen.menu.slots.firstOrNull { it.container === player.inventory && it.containerSlot == swap.inventory } ?: return false
        gameMode.handleContainerInput(screen.menu.containerId, slot.index, swap.hotbar, ContainerInput.SWAP, player)
        return true
    }

    private fun Slot.inventoryIndex(inventory: Inventory): Int? = containerSlot.takeIf { container === inventory }

    private const val DEFAULT_LAST_COLUMN_SLOT = 8.0
    private const val PENDING_COLOR = 0xFFFFFFFF.toInt()
    private const val OPAQUE = 0xFF000000.toInt()
    private const val BADGE_SCALE = 0.65f
    private const val SLOT_CENTER = 8f
    private const val STRONG_ALPHA = 0x60
    private const val FAINT_ALPHA = 0x24
}

internal class SlotBindingStore(private val path: Path) {
    private var writable = true
    var bindings = emptyMap<Int, Int>()
        private set

    fun load() {
        writable = false
        bindings = JsonFiles.readRecoverable(path) { content, _ ->
            val stored = JsonFiles.prettyJson.decodeFromString<Map<Int, Int>>(content)
            require(stored.all { (inventory, hotbar) -> SlotBindingLogic.isInventory(inventory) && SlotBindingLogic.isHotbar(hotbar) }) {
                "Invalid slot binding"
            }
            stored
        }.orEmpty()
        writable = true
    }

    fun bind(inventory: Int, hotbar: Int) {
        require(SlotBindingLogic.isInventory(inventory) && SlotBindingLogic.isHotbar(hotbar))
        save(bindings + (inventory to hotbar))
    }

    fun unbind(inventory: Int) = save(bindings - inventory)

    private fun save(next: Map<Int, Int>) {
        if (!writable) throw IOException("reload slot bindings before saving")
        val content = if (next.isEmpty()) null else JsonFiles.prettyJson.encodeToString<Map<Int, Int>>(next.toSortedMap())
        JsonFiles.writeOrDelete(path, "gsm-slot-binding-", content)
        bindings = next
    }
}

internal object SlotBindingLogic {
    data class Binding(val inventory: Int, val hotbar: Int)

    data class Swap(val inventory: Int, val hotbar: Int)

    fun isHotbar(index: Int): Boolean = index in 0 until Inventory.SELECTION_SIZE

    fun isInventory(index: Int): Boolean = index in Inventory.SELECTION_SIZE until Inventory.INVENTORY_SIZE

    fun pair(first: Int, second: Int): Binding? = when {
        isInventory(first) && isHotbar(second) -> Binding(first, second)
        isHotbar(first) && isInventory(second) -> Binding(second, first)
        else -> null
    }

    fun swapFor(index: Int, bindings: Map<Int, Int>): Swap? = when {
        isInventory(index) -> bindings[index]?.let { Swap(index, it) }
        isHotbar(index) -> bindings.entries.filter { it.value == index }.minOfOrNull { it.key }?.let { Swap(it, index) }
        else -> null
    }

    fun partners(index: Int, bindings: Map<Int, Int>): Set<Int> = when {
        isInventory(index) -> setOfNotNull(bindings[index])
        isHotbar(index) -> bindings.filterValues { it == index }.keys
        else -> emptySet()
    }

    fun columnHotbar(index: Int, lastColumnHotbar: Int): Int? {
        if (!isInventory(index)) return null
        val column = index % Inventory.SELECTION_SIZE
        return if (column == Inventory.SELECTION_SIZE - 1) lastColumnHotbar.coerceIn(0, Inventory.SELECTION_SIZE - 1) else column
    }
}
