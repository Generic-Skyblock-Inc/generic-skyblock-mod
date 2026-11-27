package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.render.ContainerSearch
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.stripFormatting
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack
import org.slf4j.LoggerFactory
import java.io.IOException

internal object ItemProtection : Feature(
    "item_protection", "Item Protection", "stops protected items from being sold, salvaged, traded or dropped", Category.GENERAL,
    defaultEnabled = true,
) {
    private val key = keybind("protect_key", "Protect item key", "key.keyboard.v")
    private val store by lazy { ItemProtectionStore(FabricLoader.getInstance().configDir.resolve("gsm/protected-items.json")) }
    private val logger = LoggerFactory.getLogger(ItemProtection::class.java)
    private var storeState = StoreState.UNLOADED

    private enum class StoreState { UNLOADED, READY, UNREADABLE, UNREADABLE_REPORTED }

    init {
        listen<KeyPressEvent>(GsmMod.events, priority = 50) { event ->
            if (!event.consumed && handleKey(event.key)) event.consume()
        }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events) { event ->
            if (store.isEmpty) return@listen
            for (slot in event.screen.menu.slots) {
                if (!slot.isActive || !slot.hasItem() || !isProtected(slot.item)) continue
                event.graphics.fill(slot.x - 1, slot.y + 12, slot.x + 4, slot.y + 17, MARK_OUTER)
                event.graphics.fill(slot.x, slot.y + 13, slot.x + 3, slot.y + 16, MARK_INNER)
            }
        }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (storeState == StoreState.UNREADABLE && event.client.player != null && GsmMod.skyBlock.inSkyBlock) {
                storeState = StoreState.UNREADABLE_REPORTED
                ClientFeedback.sendClientMessage("Item protection is off: could not read protected-items.json")
            }
        }
    }

    override fun onEnable() {
        storeState = try {
            store.load()
            StoreState.READY
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read protected items", error)
            StoreState.UNREADABLE
        }
    }

    private fun handleKey(event: KeyEvent): Boolean {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock || !InputUtil.matchesKey(key.value, event)) return false
        if (ContainerSearch.capturesInput()) return false
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return false
        val stack = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`()?.item?.takeUnless(ItemStack::isEmpty)
            ?: return false
        val uuid = SkyBlockItemUtil.metadata(stack).uuid
        when {
            storeState != StoreState.READY -> ClientFeedback.sendActionbar("Could not read protected items")
            uuid == null || !ItemProtectionStore.validUuid(uuid) -> ClientFeedback.sendActionbar("This item cant be protected")
            else -> try {
                val protected = store.toggle(uuid)
                ClientFeedback.sendActionbar(if (protected) "Item protected" else "Item unprotected")
            } catch (error: IOException) {
                logger.warn("Could not save protected items", error)
                ClientFeedback.sendActionbar("Could not save protected items")
            }
        }
        return true
    }

    fun blockHotbarDrop(): Boolean {
        if (!active()) return false
        val player = Minecraft.getInstance().player ?: return false
        return feedbackIfBlocked(isProtected(player.inventory.selectedItem))
    }

    fun blockContainerClick(containerId: Int, slotNumber: Int, button: Int, input: ContainerInput, player: Player): Boolean {
        if (!active()) return false
        val menu = player.containerMenu
        if (menu.containerId != containerId) return false
        val inventory = player.inventory
        val slot = menu.slots.getOrNull(slotNumber)
        val inPlayerInventory = slot?.container === inventory
        val swapItem = if (input != ContainerInput.SWAP) null else when (button) {
            in 0..8 -> inventory.getItem(button)
            Inventory.SLOT_OFFHAND -> inventory.getItem(Inventory.SLOT_OFFHAND)
            else -> null
        }
        val menuKind = menuKind(menu, inventory)
        val bulkSell = menuKind == ItemProtectionRules.Menu.NPC_SHOP && !inPlayerInventory &&
            slot != null && stripFormatting(slot.item.hoverName.string).trim() == SELL_INVENTORY
        val click = ItemProtectionRules.Click(
            menu = menuKind,
            input = input,
            outside = slotNumber == AbstractContainerMenu.SLOT_CLICKED_OUTSIDE,
            slotInPlayerInventory = inPlayerInventory,
            slotProtected = slot != null && isProtected(slot.item),
            carriedProtected = isProtected(menu.carried),
            swapProtected = swapItem != null && isProtected(swapItem),
            bulkSell = bulkSell,
            inventoryHasProtected = bulkSell && (0 until inventory.containerSize).any { isProtected(inventory.getItem(it)) },
        )
        return feedbackIfBlocked(ItemProtectionRules.blocks(click))
    }

    private fun active(): Boolean = enabled && GsmMod.skyBlock.inSkyBlock && storeState == StoreState.READY && !store.isEmpty

    private fun menuKind(menu: AbstractContainerMenu, inventory: Inventory): ItemProtectionRules.Menu {
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*>
        if (screen == null || screen.menu !== menu) return ItemProtectionRules.Menu.OTHER
        val containerItems = menu.slots.filter { it.container !== inventory && it.hasItem() }.map { slot ->
            ItemProtectionRules.MenuItem(slot.item.hoverName.string, SkyBlockItemUtil.metadata(slot.item).lore)
        }
        return ItemProtectionRules.menu(screen.title.string, containerItems)
    }

    private fun isProtected(stack: ItemStack): Boolean =
        !stack.isEmpty && store.protects(SkyBlockItemUtil.metadata(stack).uuid)

    private fun feedbackIfBlocked(blocked: Boolean): Boolean {
        if (blocked) {
            ClientFeedback.sendActionbar("Item is protected")
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), volume = 0.35f, pitch = 0.9f)
        }
        return blocked
    }

    private const val SELL_INVENTORY = "Sell Inventory"
    private const val MARK_OUTER = 0xFF2E5C8A.toInt()
    private const val MARK_INNER = 0xFF8FC7FF.toInt()
}

internal object ItemProtectionRules {
    enum class Menu { NPC_SHOP, SALVAGE, TRADE, AUCTION, OTHER }

    data class MenuItem(val name: String, val lore: List<String>)

    data class Click(
        val menu: Menu,
        val input: ContainerInput,
        val outside: Boolean,
        val slotInPlayerInventory: Boolean,
        val slotProtected: Boolean,
        val carriedProtected: Boolean,
        val swapProtected: Boolean,
        val bulkSell: Boolean,
        val inventoryHasProtected: Boolean,
    )

    private val sellButtons = setOf("Sell Item", "Sell Inventory")
    private val auctionCreateTitles = setOf("Create Auction", "Create BIN Auction")

    fun menu(title: String, containerItems: List<MenuItem>): Menu {
        val cleanTitle = stripFormatting(title)
        return when {
            cleanTitle.trim().startsWith("Salvage Items") -> Menu.SALVAGE
            cleanTitle.startsWith("You  ") -> Menu.TRADE
            cleanTitle.trim().let { it in auctionCreateTitles || it.endsWith("Auction House") } -> Menu.AUCTION
            containerItems.any { item ->
                stripFormatting(item.name).trim() in sellButtons ||
                    item.lore.any { stripFormatting(it).contains("buyback", ignoreCase = true) }
            } -> Menu.NPC_SHOP
            else -> Menu.OTHER
        }
    }

    fun blocks(click: Click): Boolean {
        if (click.outside) return click.carriedProtected && (click.input == ContainerInput.PICKUP || click.input == ContainerInput.THROW)
        if (click.input == ContainerInput.THROW) return click.slotProtected
        if (click.menu == Menu.OTHER) return false
        if (click.carriedProtected && (click.input == ContainerInput.QUICK_CRAFT || click.input == ContainerInput.PICKUP_ALL)) return true
        if (click.bulkSell && click.inventoryHasProtected) return true
        return when (click.input) {
            ContainerInput.PICKUP -> if (click.slotInPlayerInventory) click.slotProtected else click.carriedProtected
            ContainerInput.QUICK_MOVE -> click.slotInPlayerInventory && click.slotProtected
            ContainerInput.SWAP -> click.swapProtected || click.slotInPlayerInventory && click.slotProtected
            else -> false
        }
    }
}
