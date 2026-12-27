package dev.gsm.features.inventory

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.BlockInteractEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.HudRenderEvent
import dev.gsm.core.event.ItemUseEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.NeuRepo
import dev.gsm.core.repo.NeuRepoIndex
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemData
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.ItemValueTooltip
import dev.gsm.features.economy.MarketPrices
import dev.gsm.features.general.RepeatConfirmation
import dev.gsm.features.general.profileviewer.ProfileNetworth
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.ToggleSetStore
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import kotlinx.serialization.builtins.serializer
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

@GsmFeature
internal object ItemProtection : Feature(
    "item_protection", "Item Protection", "stops protected items from being sold, salvaged, traded or dropped", Category.INVENTORY,
    defaultEnabled = true,
) {
    private val key = keybind("protect_key", "Protect Item Key", "key.keyboard.v")
    private val protectStarred = group("Auto Protect") { toggle("protect_starred", "Starred Items") }
    private val protectRecombobulated = group("Auto Protect") { toggle("protect_recombobulated", "Recombobulated Items") }
    private val valueThresholdMillions = group("Value Protection") {
        slider("value_threshold_millions", "Protect Items Worth Over (millions)", 0.0, 0.0..1000.0)
            .describedAs("0 is off, sell salvage or drop again within 3s to confirm")
    }
    private val noGhostPlace = toggle("no_ghost_place", "Don't Place Ability Items")
        .describedAs("stops ghost blocks from heads and blocks like the flower of truth or power orbs")
    private val blockSkyBlockSkulls = toggle("block_skyblock_skulls", "Don't Place SkyBlock Player Heads", true)
        .describedAs("stops placing skyblock skull items like accessories and orbs")
    private val confirmEvolvingItems = toggle("confirm_evolving_items", "Confirm Evolving Items", true)
        .describedAs("right click again within 3s to use evolving items before they finish")
    private val store by lazy { ItemProtectionStore(with(GsmPaths.default) { resolveFile(protectedItemsFile) }) }
    private val logger = LoggerFactory.getLogger(ItemProtection::class.java)
    private var storeState = StoreState.UNLOADED
    private val valueConfirm = RepeatConfirmation(VALUE_CONFIRM_MS)
    private val evolvingConfirm = EvolvingUseGuard(VALUE_CONFIRM_MS)
    private var valuation: Valuation? = null

    private class Valuation(val repo: NeuRepoIndex?, val priceVersion: Long, val networth: ProfileNetworth)

    private enum class StoreState { UNLOADED, READY, UNREADABLE, UNREADABLE_REPORTED }

    init {
        listen<KeyPressEvent>(GsmMod.events, priority = 50) { event ->
            if (!event.consumed && handleKey(event.key)) event.consume()
        }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events) { event ->
            if (!hasProtections()) return@listen
            for (slot in event.screen.menu.slots) {
                if (!slot.isActive || !slot.hasItem() || !isProtected(slot.item)) continue
                event.graphics.fill(slot.x - 1, slot.y + 12, slot.x + 4, slot.y + 17, MARK_OUTER)
                event.graphics.fill(slot.x, slot.y + 13, slot.x + 3, slot.y + 16, MARK_INNER)
            }
        }
        listen<TooltipEvent>(GsmMod.events) { event ->
            if (GsmMod.skyBlock.inSkyBlock && hasProtections() && isProtected(event.stack)) {
                event.lines.add(Component.literal("Protected").withStyle(ChatFormatting.AQUA))
            }
        }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (confirmEvolvingItems.value) {
                evolvingConfirm.onTick(event.client.options.keyUse.isDown)
            } else {
                evolvingConfirm.reset()
            }
            if (storeState == StoreState.UNREADABLE && event.client.player != null && GsmMod.skyBlock.inSkyBlock) {
                storeState = StoreState.UNREADABLE_REPORTED
                ClientFeedback.sendClientError("item protection off, couldnt read protected-items.json")
            }
        }
        listen<BlockInteractEvent>(GsmMod.events) { event ->
            if (!event.cancelled && blocksEvolvingUse(event.player, event.hand)) event.cancel()
        }
        listen<ItemUseEvent>(GsmMod.events) { event ->
            if (!event.cancelled && blocksEvolvingUse(event.player, event.hand)) event.cancel()
        }
        listen<HudRenderEvent>(GsmMod.events) {
            if (evolvingConfirm.awaitingRelease && !Minecraft.getInstance().options.keyUse.isDown) {
                evolvingConfirm.onUseKeyReleased()
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { evolvingConfirm.reset() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { evolvingConfirm.reset() }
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

    override fun onDisable() {
        valueConfirm.reset()
        evolvingConfirm.reset()
    }

    private fun handleKey(event: KeyEvent): Boolean {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock || !InputUtil.matchesKey(key.value, event)) return false
        if (ContainerSearch.screenTakesText()) return false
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
        val stack = player.inventory.selectedItem
        if (feedbackIfBlocked(isProtected(stack))) return true
        val value = protectedValue(stack) ?: return false
        val metadata = SkyBlockItemUtil.metadata(stack)
        return blockUnlessConfirmed("drop:${metadata.uuid ?: metadata.id}", value)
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
        if (feedbackIfBlocked(ItemProtectionRules.blocks(click))) return true
        val dropping = input == ContainerInput.THROW || click.outside
        if (!dropping && menuKind != ItemProtectionRules.Menu.NPC_SHOP && menuKind != ItemProtectionRules.Menu.SALVAGE) return false
        val values = listOfNotNull(slot?.item, menu.carried, swapItem).mapNotNull(::protectedValue)
        val valueClick = click.copy(
            slotProtected = slot != null && protectedValue(slot.item) != null,
            carriedProtected = protectedValue(menu.carried) != null,
            swapProtected = swapItem != null && protectedValue(swapItem) != null,
            inventoryHasProtected = bulkSell && (0 until inventory.containerSize).any { protectedValue(inventory.getItem(it)) != null },
        )
        if (!ItemProtectionRules.blocks(valueClick)) return false
        return blockUnlessConfirmed("click:$containerId:$slotNumber:$button:$input", values.maxOrNull())
    }

    @JvmStatic
    fun blocksPlacing(stack: ItemStack): Boolean {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock) return false
        val metadata = SkyBlockItemUtil.metadata(stack)
        if (noGhostPlace.value && ItemPlaceRules.blocks(metadata.id)) return true
        return blockSkyBlockSkulls.value && stack.`is`(Items.PLAYER_HEAD) &&
            ItemPlaceRules.blocksSkull(metadata.id, metadata.lore, GsmMod.skyBlock.island)
    }

    private fun blocksEvolvingUse(player: Player, hand: InteractionHand): Boolean {
        if (!confirmEvolvingItems.value || !GsmMod.skyBlock.inSkyBlock) return false
        val stack = player.getItemInHand(hand)
        if (stack.isEmpty) return false
        val metadata = SkyBlockItemUtil.metadata(stack)
        val id = metadata.id ?: return false
        if (!EvolvingItemLogic.isUnevolvedConsumable(id, metadata.lore)) return false
        val slot = if (hand == InteractionHand.MAIN_HAND) player.inventory.selectedSlot else Inventory.SLOT_OFFHAND
        val key = EvolvingItemLogic.itemKey(id, metadata.uuid, slot)
        return when (evolvingConfirm.tryUse(key, nowMs(), Minecraft.getInstance().options.keyUse.isDown)) {
            EvolvingUseAction.ALLOW -> false
            EvolvingUseAction.BLOCK_AND_WARN -> {
                ClientFeedback.sendActionbar("not evolved yet, click again to use")
                ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), volume = 0.35f, pitch = 0.9f)
                true
            }
            EvolvingUseAction.BLOCK_SILENT -> true
        }
    }

    private fun active(): Boolean = enabled && GsmMod.skyBlock.inSkyBlock && storeState == StoreState.READY && hasProtections()

    private fun hasProtections(): Boolean =
        !store.isEmpty || protectStarred.value || protectRecombobulated.value || valueThresholdMillions.value > 0.0

    private fun protectedValue(stack: ItemStack): Double? {
        val threshold = valueThresholdMillions.value * 1_000_000
        if (threshold <= 0.0 || stack.isEmpty) return null
        return ItemProtectionValue.protectedValue(stackValue(stack), threshold)
    }

    private fun stackValue(stack: ItemStack): Double {
        val snapshot = GsmMod.prices.currentSnapshot()
        val repo = NeuRepo.index
        val current = valuation?.takeIf { it.repo === repo && it.priceVersion == snapshot.snapshotVersion }
            ?: Valuation(repo, snapshot.snapshotVersion, ProfileNetworth(MarketPrices(snapshot), repo, ItemValueTooltip.currentRules()))
                .also { valuation = it }
        return current.networth.itemValue(stack)
    }

    private fun blockUnlessConfirmed(key: String, value: Double?): Boolean {
        if (valueConfirm.confirm(key, nowMs())) return false
        val worth = value?.let { "worth ${formatCoins(it)}, " }.orEmpty()
        ClientFeedback.sendActionbar("${worth}do it again to confirm")
        ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), volume = 0.35f, pitch = 0.9f)
        return true
    }

    private fun menuKind(menu: AbstractContainerMenu, inventory: Inventory): ItemProtectionRules.Menu {
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*>
        if (screen == null || screen.menu !== menu) return ItemProtectionRules.Menu.OTHER
        val containerItems = menu.slots.filter { it.container !== inventory && it.hasItem() }.map { slot ->
            ItemProtectionRules.MenuItem(slot.item.hoverName.string, SkyBlockItemUtil.metadata(slot.item).lore)
        }
        return ItemProtectionRules.menu(screen.title.string, containerItems)
    }

    private fun isProtected(stack: ItemStack): Boolean {
        if (stack.isEmpty) return false
        val metadata = SkyBlockItemUtil.metadata(stack)
        if (store.protects(metadata.uuid)) return true
        if (metadata.id == null) return false
        return (protectStarred.value && metadata.stars > 0) || (protectRecombobulated.value && isRecombobulated(stack))
    }

    private fun isRecombobulated(stack: ItemStack): Boolean =
        (SkyBlockItemData.tag(stack)?.getInt("rarity_upgrades")?.orElse(0) ?: 0) > 0

    private fun feedbackIfBlocked(blocked: Boolean): Boolean {
        if (blocked) {
            ClientFeedback.sendActionbar("Item is protected")
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), volume = 0.35f, pitch = 0.9f)
        }
        return blocked
    }

    private const val SELL_INVENTORY = "Sell Inventory"
    private const val VALUE_CONFIRM_MS = 3_000L
    private const val MARK_OUTER = 0xFF2E5C8A.toInt()
    private const val MARK_INNER = 0xFF8FC7FF.toInt()
}

internal class ItemProtectionStore(path: Path) :
    ToggleSetStore<String>(path, "gsm-item-protection-", String.serializer(), "Invalid item uuid", { validUuid(it) }) {
    fun protects(uuid: String?): Boolean = contains(uuid)

    companion object {
        fun validUuid(uuid: String): Boolean = uuid.isNotBlank() && uuid.length <= 64 && uuid.none(Char::isWhitespace)
    }
}

internal object ItemProtectionValue {
    fun protectedValue(unitValue: Double, threshold: Double): Double? =
        unitValue.takeIf { threshold > 0.0 && it.isFinite() && it >= threshold }
}

internal object ItemPlaceRules {
    private val exactIds = setOf(
        "BOUQUET_OF_LIES", "FLOWER_OF_TRUTH", "BAT_WAND", "STARRED_BAT_WAND", "INFINITE_SPIRIT_LEAP", "ROYAL_PIGEON",
        "ARROW_SWAPPER", "JINGLE_BELLS", "FIRE_FREEZE_STAFF", "UMBERELLA", "ETHERWARP_CONDUIT", "KUUDRA_SHOP_ITEM",
    )
    private val idSuffixes = listOf("_TUBA", "_POWER_ORB", "_POCKET_BLACK_HOLE", "_FISHING_NET")
    private val skullBlockedLore = listOf("ACCESSORY", "HATCCESSORY", "POWER STONE", "REFORGE STONE", "ABILITY:", "POWER ORB")
    private val skullAllowedLore = listOf("FURNITURE", "PLACEABLE")

    fun blocks(id: String?): Boolean {
        if (id.isNullOrEmpty()) return false
        return id in exactIds || id.startsWith("ABIPHONE") || idSuffixes.any(id::endsWith)
    }

    fun blocksSkull(id: String?, lore: List<String>, island: SkyBlockIsland): Boolean {
        if (id.isNullOrEmpty()) return false
        if ("_GENERATOR_" in id || "_MINION_" in id) return false
        val cleanLore = lore.map { dev.gsm.util.stripFormatting(it).uppercase() }
        if (cleanLore.any { line -> skullAllowedLore.any(line::contains) }) return false
        if (island != SkyBlockIsland.PRIVATE_ISLAND && island != SkyBlockIsland.GARDEN) return true
        return cleanLore.any { line -> skullBlockedLore.any(line::contains) }
    }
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
