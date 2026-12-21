package dev.gsm.features.inventory

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.HotbarSlotRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.core.skyblock.SkyBlockState
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.ToggleSetStore
import dev.gsm.util.highlightSlotAt
import dev.gsm.util.stripFormatting
import kotlinx.serialization.builtins.serializer
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.EquipmentSlot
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
import java.nio.file.Path
import java.util.UUID

internal enum class LockStyle(val label: String) { PADLOCK("padlock"), TINT("tint") }

@GsmFeature
internal object SlotLock : Feature(
    "slot_lock", "Slot Lock", "protects locked inventory slots", Category.INVENTORY, defaultEnabled = true,
) {
    private val key = keybind("lock_key", "Lock Slot Key", "key.keyboard.l")
    private val style = dropdown("lock_style", "Lock Style", LockStyle.entries.map(LockStyle::label), LockStyle.PADLOCK.label)
    private val lockColor = color("lock_color", "Lock Color", 0xFFEBB673.toInt())
    private val logger = LoggerFactory.getLogger(SlotLock::class.java)
    private val profiles = ProfileScoped.tracked("locked slots") { uuid, profile -> SlotLockStore(GsmPaths.default, uuid, profile).apply { load() } }
    private var onSkyBlock = false
    private const val OPAQUE = 0xFF000000.toInt()
    private const val PADLOCK_SHACKLE = 0xFF6D4B31.toInt()
    private const val TINT_ALPHA = 0x50

    init {
        listen<KeyPressEvent>(GsmMod.events, priority = 50) { event ->
            if (!event.consumed && handleKey(event.key)) event.consume()
        }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events) { event ->
            val locks = activeLocks() ?: return@listen
            val inventory = Minecraft.getInstance().player?.inventory ?: return@listen
            for (slot in event.screen.menu.slots) {
                if (!slot.isActive || !locks.protects(slot.inventoryIndex(inventory))) continue
                drawLockMarker(event.graphics, slot.x, slot.y)
            }
        }
        listen<HotbarSlotRenderEvent.Before>(GsmMod.events) { event ->
            if (activeLocks()?.protects(event.inventorySlot) == true) drawLockMarker(event.graphics, event.x, event.y)
        }
    }

    private fun activeLocks(): SlotLockStore? {
        onSkyBlock = SlotLockGuard.stillOnSkyBlock(onSkyBlock, GsmMod.skyBlock)
        return if (onSkyBlock) profiles.current else null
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

    private fun handleKey(event: KeyEvent): Boolean {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock || !InputUtil.matchesKey(key.value, event)) return false
        if (ContainerSearch.screenTakesText()) return false
        val client = Minecraft.getInstance()
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return false
        val inventory = client.player?.inventory ?: return false
        val index = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`()?.inventoryIndex(inventory) ?: return false
        val locks = profiles.writable
        if (locks == null) {
            ClientFeedback.sendActionbar(if (profiles.key != null && profiles.current == null) "couldnt read locked slots" else "profile not detected yet")
            return true
        }
        try {
            val locked = locks.toggle(index)
            ClientFeedback.sendActionbar(if (locked) "slot locked" else "slot unlocked")
        } catch (error: IOException) {
            logger.warn("Could not save locked slots", error)
            ClientFeedback.sendActionbar("couldnt save locked slots")
        }
        return true
    }

    @JvmStatic
    fun blockHotbarAction(offhandSwap: Boolean): Boolean {
        if (!offhandSwap && ItemProtection.blockHotbarDrop()) return true
        if (!enabled) return false
        val locks = activeLocks() ?: return false
        val player = Minecraft.getInstance().player ?: return false
        val inventory = player.inventory
        val blocked = if (offhandSwap) locks.protectsClick(inventory.selectedSlot, Inventory.SLOT_OFFHAND)
            else !inventory.selectedItem.isEmpty && locks.protects(inventory.selectedSlot)
        return feedbackIfBlocked(blocked)
    }

    @JvmStatic
    fun blockContainerClick(containerId: Int, slotNumber: Int, button: Int, input: ContainerInput, player: Player): Boolean {
        if (ItemProtection.blockContainerClick(containerId, slotNumber, button, input, player)) return true
        return feedbackIfBlocked(shouldBlockContainerClick(containerId, slotNumber, button, input, player))
    }

    private fun shouldBlockContainerClick(containerId: Int, slotNumber: Int, button: Int, input: ContainerInput, player: Player): Boolean {
        if (!enabled) return false
        val locks = activeLocks()?.takeUnless { it.isEmpty } ?: return false
        val menu = player.containerMenu
        if (menu.containerId != containerId) return false
        val inventory = player.inventory
        val slot = menu.slots.getOrNull(slotNumber)
        val target = slot?.inventoryIndex(inventory)
        if (input == ContainerInput.PICKUP_ALL && slot != null && (!slot.hasItem() || !slot.mayPickup(player))) {
            return pickupAllTouchesLock(locks, menu, player, button != 0)
        }
        val swap = button.takeIf { input == ContainerInput.SWAP && (it in 0..8 || it == Inventory.SLOT_OFFHAND) }
        if (swap != null && SlotBinding.isBoundSwap(Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*>, slot, swap)) {
            return false
        }
        if (locks.protectsClick(target, swap)) return true
        if (slot == null || slot.item.isEmpty) return false
        if (input == ContainerInput.QUICK_MOVE && button in 0..1 && menu is InventoryMenu && slot.mayPickup(player)) {
            val destinations = inventoryMoveSlots(menu, slotNumber, player, slot.item)
            return SlotLockGuard.wouldQuickMoveAffectLockedSlot(slot.item.count, moveDestinations(locks, destinations, inventory, slot.item))
        }
        if (target != null) return false
        if (input == ContainerInput.QUICK_MOVE && button in 0..1 && slot.container !== inventory &&
            slot.mayPickup(player) && quickMoveTouchesLock(locks, menu, inventory, slotNumber, slot.item)
        ) return true
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return false
        if (screen.menu !== menu) return false
        val name = stripFormatting(slot.item.hoverName.string).trim()
        val salvage = stripFormatting(screen.title.string).trim().startsWith("Salvage Items")
        val npcShop = !salvage && menu.slots.any { it.container !== inventory && stripFormatting(it.item.hoverName.string).trim() in sellButtons }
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

    private fun pickupAllTouchesLock(locks: SlotLockStore, menu: AbstractContainerMenu, player: Player, reverse: Boolean): Boolean {
        val carried = menu.carried
        if (carried.isEmpty) return false
        var space = carried.maxStackSize - carried.count
        val slots = if (reverse) menu.slots.asReversed() else menu.slots
        for (fullStacks in listOf(false, true)) {
            for (slot in slots) {
                if (space <= 0) return false
                val item = slot.item
                if (item.isEmpty || (item.count == item.maxStackSize) != fullStacks ||
                    !ItemStack.isSameItemSameComponents(item, carried) || !slot.mayPickup(player) ||
                    !menu.canTakeItemForPickAll(carried, slot)
                ) continue
                if (locks.protects(slot.inventoryIndex(player.inventory))) return true
                space -= item.count
            }
        }
        return false
    }

    private fun quickMoveTouchesLock(
        locks: SlotLockStore, menu: AbstractContainerMenu, inventory: Inventory, sourceIndex: Int, source: ItemStack,
    ): Boolean {
        val reverse = when (menu) {
            is AbstractMountInventoryMenu, is BeaconMenu, is BrewingStandMenu, is ChestMenu, is CrafterMenu,
            is DispenserMenu, is EnchantmentMenu, is HopperMenu, is ShulkerBoxMenu -> true
            is CraftingMenu -> sourceIndex == 0
            is AbstractFurnaceMenu, is CartographyTableMenu, is GrindstoneMenu, is MerchantMenu -> sourceIndex == 2
            is ItemCombinerMenu -> sourceIndex == menu.resultSlot
            is LoomMenu -> sourceIndex == 3
            is StonecutterMenu -> sourceIndex == 1
            else -> return false
        }
        val slots = if (reverse) menu.slots.asReversed() else menu.slots
        val inventorySlots = slots.filter { slot -> slot.inventoryIndex(inventory)?.let { it < Inventory.INVENTORY_SIZE } == true }
        val destinations = moveDestinations(locks, inventorySlots, inventory, source)
        val repeatsWithRemainder = !(menu is CraftingMenu && sourceIndex == 0 || menu is StonecutterMenu && sourceIndex == 1)
        return SlotLockGuard.wouldQuickMoveAffectLockedSlot(source.count, destinations, repeatsWithRemainder)
    }

    private fun inventoryMoveSlots(menu: InventoryMenu, sourceIndex: Int, player: Player, stack: ItemStack): List<Slot> {
        val slots = menu.slots
        val inventory = slots.subList(InventoryMenu.INV_SLOT_START, InventoryMenu.USE_ROW_SLOT_END)
        if (sourceIndex == InventoryMenu.RESULT_SLOT) return inventory.asReversed()
        if (sourceIndex < InventoryMenu.INV_SLOT_START) return inventory

        val equipment = player.getEquipmentSlotForItem(stack)
        val equipmentIndex = when {
            equipment.type == EquipmentSlot.Type.HUMANOID_ARMOR -> InventoryMenu.ARMOR_SLOT_END - 1 - equipment.index
            equipment == EquipmentSlot.OFFHAND -> InventoryMenu.SHIELD_SLOT
            else -> null
        }
        val vacantEquipment = equipmentIndex?.takeIf { it != sourceIndex }?.let(slots::get)?.takeUnless(Slot::hasItem)
        if (vacantEquipment != null) return listOf(vacantEquipment)

        return when (sourceIndex) {
            in InventoryMenu.INV_SLOT_START until InventoryMenu.INV_SLOT_END ->
                slots.subList(InventoryMenu.USE_ROW_SLOT_START, InventoryMenu.USE_ROW_SLOT_END)
            in InventoryMenu.USE_ROW_SLOT_START until InventoryMenu.USE_ROW_SLOT_END ->
                slots.subList(InventoryMenu.INV_SLOT_START, InventoryMenu.INV_SLOT_END)
            else -> inventory
        }
    }

    private fun moveDestinations(
        locks: SlotLockStore, slots: List<Slot>, inventory: Inventory, source: ItemStack,
    ): List<SlotLockGuard.Destination> =
        slots.mapNotNull { slot ->
            val index = slot.inventoryIndex(inventory) ?: return@mapNotNull null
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

    private fun feedbackIfBlocked(blocked: Boolean): Boolean {
        if (blocked) {
            ClientFeedback.sendActionbar("slot locked")
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), volume = 0.35f, pitch = 1.1f)
        }
        return blocked
    }

    private fun Slot.inventoryIndex(inventory: Inventory): Int? =
        containerSlot.takeIf { container === inventory && SlotLockStore.validIndex(it) }

    private val sellButtons = setOf("Sell Item", "Sell Inventory")
}

internal class SlotLockStore(path: Path) :
    ToggleSetStore<Int>(path, "gsm-slot-lock-", Int.serializer(), "Invalid inventory slot index", { validIndex(it) }) {
    constructor(paths: GsmPaths, uuid: UUID, profile: String) :
        this(paths.profileFile(uuid.toString(), profile, "locked-slots", "locked-slots", paths.resolveFile(paths.lockedSlotsFile)))

    fun protects(index: Int?): Boolean = contains(index)

    fun protectsClick(target: Int?, swapTarget: Int? = null): Boolean = protects(target) || protects(swapTarget)

    companion object {
        fun validIndex(index: Int): Boolean = index in 0..40
    }
}

internal object SlotLockGuard {
    data class Destination(val locked: Boolean, val mergeSpace: Int = 0, val emptySpace: Int = 0)

    fun stillOnSkyBlock(wasOnSkyBlock: Boolean, state: SkyBlockState): Boolean {
        val location = state.hypixelLocation
        return when {
            state.inSkyBlock || location?.inSkyBlock == true -> true
            location != null || state.scoreboardLines.isNotEmpty() -> false
            else -> wasOnSkyBlock
        }
    }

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
