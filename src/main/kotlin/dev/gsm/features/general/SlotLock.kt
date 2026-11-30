package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.HotbarSlotRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.render.ContainerSearch
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.highlightSlotAt
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.AbstractFurnaceMenu
import net.minecraft.world.inventory.AbstractMountInventoryMenu
import net.minecraft.world.inventory.BeaconMenu
import net.minecraft.world.inventory.BrewingStandMenu
import net.minecraft.world.inventory.CartographyTableMenu
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.CrafterMenu
import net.minecraft.world.inventory.CraftingMenu
import net.minecraft.world.inventory.DispenserMenu
import net.minecraft.world.inventory.EnchantmentMenu
import net.minecraft.world.inventory.GrindstoneMenu
import net.minecraft.world.inventory.HopperMenu
import net.minecraft.world.inventory.InventoryMenu
import net.minecraft.world.inventory.ItemCombinerMenu
import net.minecraft.world.inventory.LoomMenu
import net.minecraft.world.inventory.MerchantMenu
import net.minecraft.world.inventory.ShulkerBoxMenu
import net.minecraft.world.inventory.Slot
import net.minecraft.world.inventory.StonecutterMenu
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException

internal enum class LockStyle(val label: String) { PADLOCK("padlock"), TINT("tint") }

internal object SlotLock : Feature(
    "slot_lock", "Slot Lock", "protects locked inventory slots", Category.GENERAL,
) {
    private val key = keybind("lock_key", "Lock slot key", "key.keyboard.l")
    private val style = dropdown("lock_style", "lock style", LockStyle.entries.map(LockStyle::label), LockStyle.PADLOCK.label)
    private val lockColor = color("lock_color", "lock color", 0xFFEBB673.toInt())
    private val locks by lazy { SlotLockStore(FabricLoader.getInstance().configDir.resolve("gsm/locked-slots.json")) }
    private val logger = LoggerFactory.getLogger(SlotLock::class.java)
    private var loaded = false
    private var lastClickBlocked = false
    private const val OPAQUE = 0xFF000000.toInt()
    private const val PADLOCK_SHACKLE = 0xFF6D4B31.toInt()
    private const val TINT_ALPHA = 0x50

    init {
        listen<KeyPressEvent>(GsmMod.events, priority = 50) { event ->
            if (!event.consumed && handleKey(event.key)) event.consume()
        }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events) { event ->
            val inventory = Minecraft.getInstance().player?.inventory ?: return@listen
            for (slot in event.screen.menu.slots) {
                if (!slot.isActive || !locks.protects(slot.inventoryIndex(inventory))) continue
                drawLockMarker(event.graphics, slot.x, slot.y)
            }
        }
        listen<HotbarSlotRenderEvent.Before>(GsmMod.events) { event ->
            if (locks.protects(event.inventorySlot)) drawLockMarker(event.graphics, event.x, event.y)
        }
    }

    private fun drawLockMarker(graphics: GuiGraphicsExtractor, x: Int, y: Int) {
        val color = lockColor.value or OPAQUE
        when (LockStyle.entries.firstOrNull { it.label == style.value } ?: LockStyle.PADLOCK) {
            LockStyle.PADLOCK -> {
                graphics.fill(x + 12, y - 1, x + 17, y + 4, color)
                graphics.fill(x + 14, y, x + 16, y + 2, PADLOCK_SHACKLE)
            }
            LockStyle.TINT -> highlightSlotAt(graphics, x, y, color, fillAlpha = TINT_ALPHA)
        }
    }

    override fun onEnable() {
        loaded = try {
            locks.load()
            true
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read locked slots", error)
            false
        }
    }

    private fun handleKey(event: KeyEvent): Boolean {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock || !InputUtil.matchesKey(key.value, event)) return false
        if (ContainerSearch.screenTakesText()) return false
        val client = Minecraft.getInstance()
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return false
        val inventory = client.player?.inventory ?: return false
        val index = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`()?.inventoryIndex(inventory) ?: return false
        if (!loaded) {
            ClientFeedback.sendActionbar("Could not read locked slots")
            return true
        }
        try {
            val locked = locks.toggle(index)
            ClientFeedback.sendActionbar(if (locked) "Slot locked" else "Slot unlocked")
        } catch (error: IOException) {
            logger.warn("Could not save locked slots", error)
            ClientFeedback.sendActionbar("Could not save locked slots")
        }
        return true
    }

    @JvmStatic
    fun blockHotbarAction(offhandSwap: Boolean): Boolean {
        if (!offhandSwap && ItemProtection.blockHotbarDrop()) return true
        if (!enabled || !GsmMod.skyBlock.inSkyBlock) return false
        val player = Minecraft.getInstance().player ?: return false
        val inventory = player.inventory
        val blocked = if (offhandSwap) locks.protectsClick(inventory.selectedSlot, Inventory.SLOT_OFFHAND)
            else !inventory.selectedItem.isEmpty && locks.protects(inventory.selectedSlot)
        return feedbackIfBlocked(blocked)
    }

    @JvmStatic
    fun blockContainerClick(containerId: Int, slotNumber: Int, button: Int, input: ContainerInput, player: Player): Boolean {
        if (ItemProtection.blockContainerClick(containerId, slotNumber, button, input, player)) {
            lastClickBlocked = true
            return true
        }
        lastClickBlocked = shouldBlockContainerClick(containerId, slotNumber, button, input, player)
        return feedbackIfBlocked(lastClickBlocked)
    }

    @JvmStatic
    fun wasLastClickBlocked(): Boolean = lastClickBlocked

    private fun shouldBlockContainerClick(containerId: Int, slotNumber: Int, button: Int, input: ContainerInput, player: Player): Boolean {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock || locks.isEmpty) return false
        val menu = player.containerMenu
        if (menu.containerId != containerId) return false
        val inventory = player.inventory
        val slot = menu.slots.getOrNull(slotNumber)
        val target = slot?.inventoryIndex(inventory)
        val swap = button.takeIf { input == ContainerInput.SWAP && (it in 0..8 || it == Inventory.SLOT_OFFHAND) }
        if (locks.protectsClick(target, swap)) return true
        if (input == ContainerInput.PICKUP_ALL && !menu.carried.isEmpty) {
            val carried = menu.carried
            if (menu.slots.any {
                    locks.protects(it.inventoryIndex(inventory)) && ItemStack.isSameItemSameComponents(it.item, carried)
                }
            ) return true
        }
        if (slot == null || slot.item.isEmpty || target != null) return false
        if (input == ContainerInput.QUICK_MOVE && button in 0..1 && slot.container !== inventory &&
            slot.mayPickup(player) && quickMoveTouchesLock(menu, inventory, slotNumber, slot.item)
        ) return true
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return false
        if (screen.menu !== menu) return false
        val name = slot.item.hoverName.string
        val salvage = screen.title.string.startsWith("Salvage Items")
        val npcShop = !salvage && menu.slots.any { it.container !== inventory && it.item.hoverName.string in sellButtons }
        if (!salvage && !npcShop) return false
        val bulkSell = npcShop && name == "Sell Inventory"
        val itemUuid = SkyBlockItemUtil.metadata(slot.item).uuid
        return (0..40).any { index ->
            if (!locks.protects(index)) return@any false
            val item = inventory.getItem(index)
            !item.isEmpty && (bulkSell || ItemStack.isSameItemSameComponents(item, slot.item) ||
                itemUuid != null && itemUuid == SkyBlockItemUtil.metadata(item).uuid)
        }
    }

    private fun quickMoveTouchesLock(menu: AbstractContainerMenu, inventory: Inventory, sourceIndex: Int, source: ItemStack): Boolean {
        val reverse = when (menu) {
            is AbstractMountInventoryMenu, is BeaconMenu, is BrewingStandMenu, is ChestMenu, is CrafterMenu,
            is DispenserMenu, is EnchantmentMenu, is HopperMenu, is ShulkerBoxMenu -> true
            is CraftingMenu, is InventoryMenu -> sourceIndex == 0
            is AbstractFurnaceMenu, is CartographyTableMenu, is GrindstoneMenu, is MerchantMenu -> sourceIndex == 2
            is ItemCombinerMenu -> sourceIndex == menu.resultSlot
            is LoomMenu -> sourceIndex == 3
            is StonecutterMenu -> sourceIndex == 1
            else -> return false
        }
        val slots = if (reverse) menu.slots.asReversed() else menu.slots
        val destinations = slots.mapNotNull { slot ->
            val index = slot.inventoryIndex(inventory) ?: return@mapNotNull null
            if (index !in 0 until Inventory.INVENTORY_SIZE) return@mapNotNull null
            val item = slot.item
            val locked = locks.protects(index)
            when {
                item.isEmpty && slot.mayPlace(source) ->
                    SlotLockGuard.Destination(locked, emptySpace = slot.getMaxStackSize(source))
                source.isStackable && ItemStack.isSameItemSameComponents(item, source) ->
                    SlotLockGuard.Destination(locked, mergeSpace = slot.getMaxStackSize(item) - item.count)
                else -> null
            }
        }
        val repeatsWithRemainder = !(menu is CraftingMenu && sourceIndex == 0 || menu is StonecutterMenu && sourceIndex == 1)
        return SlotLockGuard.wouldQuickMoveAffectLockedSlot(source.count, destinations, repeatsWithRemainder)
    }

    private fun feedbackIfBlocked(blocked: Boolean): Boolean {
        if (blocked) {
            ClientFeedback.sendActionbar("Slot locked")
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), volume = 0.35f, pitch = 1.1f)
        }
        return blocked
    }

    private fun Slot.inventoryIndex(inventory: Inventory): Int? =
        containerSlot.takeIf { container === inventory && SlotLockStore.validIndex(it) }

    private val sellButtons = setOf("Sell Item", "Sell Inventory")
}

internal object SlotLockGuard {
    data class Destination(val locked: Boolean, val mergeSpace: Int = 0, val emptySpace: Int = 0)

    fun wouldQuickMoveAffectLockedSlot(
        count: Int,
        destinations: List<Destination>,
        repeatsWithRemainder: Boolean = true,
    ): Boolean {
        if (count <= 0) return false
        var remaining = count
        for (destination in destinations) {
            if (destination.mergeSpace <= 0) continue
            if (destination.locked) return true
            remaining -= destination.mergeSpace
            if (remaining <= 0) return false
        }
        for (destination in destinations) {
            if (destination.emptySpace <= 0) continue
            if (destination.locked) return true
            remaining -= destination.emptySpace
            if (remaining <= 0 || !repeatsWithRemainder) return false
        }
        return false
    }
}
