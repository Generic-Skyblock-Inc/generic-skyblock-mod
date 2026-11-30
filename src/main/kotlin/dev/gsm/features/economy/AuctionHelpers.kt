package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.AuctionHelpersLogic.OwnAuction
import dev.gsm.features.economy.MarketOverlayLogic.AuctionStatus
import dev.gsm.features.economy.MarketOverlayLogic.Menu
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.mixin.AbstractSignEditScreenAccess
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import kotlinx.serialization.builtins.ListSerializer
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.sounds.SoundEvents
import java.text.NumberFormat
import java.util.Locale

internal object AuctionHelpers : Feature(
    "auction_helpers", "Auction Helpers", "underbid copying, outbid alerts and your auctions", Category.ECONOMY,
) {
    private const val CREATE_BIN_ITEM_SLOT = 13
    private const val MENU_READ_INTERVAL = 10
    private const val SOLD_COLOR = 0xFF55FF55.toInt()
    private const val OUTBID_COLOR = 0xFFFF5555.toInt()
    private const val EXPIRED_COLOR = 0xFFFFAA00.toInt()

    private val autoCopyUnderbid = group("Underbid") { toggle("auto_copy_underbid", "Copy underbid price", true) }
        .describedAs("copies lowest bin minus one when you add an item to a bin auction")
    private val copyKey = group("Underbid") { keybind("copy_underbid_key", "Copy underbid key") }
        .describedAs("copies the hovered items price minus one")
    private val fillPriceSign = group("Underbid") { toggle("fill_price_sign", "Fill price sign", true) }
        .describedAs("types the copied price into the auction price sign")
    private val outbidAlert = group("Alerts") { toggle("outbid_alert", "Outbid alert", true) }
    private val soldAlert = group("Alerts") { toggle("sold_alert", "Sold alert", true) }
    private val expiredAlert = group("Alerts") { toggle("expired_alert", "Expired alert", true) }
    private val display = hud("hud", "Your Auctions", HudBounds(x = 8f, y = 180f),
        listOf("Hyperion 950M 11h 4m", "Wither Relic 12.5M sold"))
    private val maxLines = slider("max_lines", "Max lines", 8.0, 1.0..20.0)

    private val store by lazy { EconomyStore(EconomyStore.configFile("auctions.json"), ListSerializer(OwnAuction.serializer()), emptyList()) }
    private val coins = NumberFormat.getIntegerInstance(Locale.US)
    private var auctions: List<OwnAuction>? = null
    private var createBinItem: Pair<String, Int>? = null
    private var pendingUnderbid: Long? = null
    private var ticks = 0

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events) { event -> tick(event.client) }
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (!event.consumed && copyKey.value.isNotEmpty() && InputUtil.matchesKey(copyKey.value, event.key) && copyHovered()) event.consume()
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            createBinItem = null
            pendingUnderbid = null
        }
        ScreenEvents.AFTER_INIT.register { client, screen, _, _ ->
            if (screen is AbstractSignEditScreen && enabled && fillPriceSign.value && GsmMod.skyBlock.inSkyBlock) fillSign(client, screen)
        }
        HudManager.registerTextHud(this, display, title = "Auctions", linesProvider = ::hudLines)
    }

    private fun current(): List<OwnAuction> = auctions ?: store.load().also { auctions = it }

    private fun update(next: List<OwnAuction>) {
        if (next == auctions) return
        auctions = next
        store.save(next)
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        when (val change = AuctionHelpersLogic.parseChat(event.plain)) {
            is AuctionHelpersLogic.ChatUpdate.Sold -> {
                update(AuctionHelpersLogic.markSold(current(), change))
                if (soldAlert.value) {
                    PopupManager.banner("auction sold", "${change.item} for ${formatCoins(change.price)}", SOLD_COLOR,
                        sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "auction_sold")
                }
            }
            is AuctionHelpersLogic.ChatUpdate.Outbid -> if (outbidAlert.value) {
                PopupManager.banner("outbid", "${change.bidder} on ${change.item}", OUTBID_COLOR,
                    sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "auction_outbid")
            }
            null -> Unit
        }
    }

    private fun tick(client: Minecraft) {
        val screen = client.gui.screen() as? AbstractContainerScreen<*>
        val title = screen?.title?.string
        if (screen != null && title != null && AuctionHelpersLogic.isCreateBinMenu(title)) readCreateBin(client, screen)
        if (++ticks % MENU_READ_INTERVAL != 0) return
        if (screen != null && title != null && MarketOverlayLogic.menu(title) == Menu.MANAGE_AUCTIONS) readManageAuctions(screen)
        checkExpired()
    }

    private fun readCreateBin(client: Minecraft, screen: AbstractContainerScreen<*>) {
        val stack = screen.chestSlots().getOrNull(CREATE_BIN_ITEM_SLOT)?.item ?: return
        val marketId = SkyBlockItemUtil.metadata(stack).marketId
        if (stack.isEmpty || marketId == null) {
            createBinItem = null
            pendingUnderbid = null
            return
        }
        val key = marketId to stack.count
        if (key == createBinItem) return
        createBinItem = key
        val unit = GsmMod.prices.currentSnapshot().let { it.lowestBinQuote(marketId) ?: it.unitPrice(marketId) } ?: return
        val underbid = AuctionHelpersLogic.underbid(unit * stack.count) ?: return
        pendingUnderbid = underbid
        if (autoCopyUnderbid.value) copy(client, underbid)
    }

    private fun readManageAuctions(screen: AbstractContainerScreen<*>) {
        val slots = screen.chestSlots().filter { it.isActive && it.hasItem() }
        if (slots.isEmpty()) return
        val now = System.currentTimeMillis()
        val parsed = slots.mapNotNull { slot ->
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            AuctionHelpersLogic.parseOwnAuction(metadata.displayName, metadata.lore, now)
        }
        update(parsed)
    }

    private fun checkExpired() {
        val before = current()
        val after = AuctionHelpersLogic.expire(before, System.currentTimeMillis())
        if (after == before) return
        if (expiredAlert.value) {
            after.filterIndexed { index, auction -> auction.status == AuctionStatus.EXPIRED && before[index].status != AuctionStatus.EXPIRED }
                .forEach { PopupManager.banner("auction expired", it.item, EXPIRED_COLOR, tag = "auction_expired") }
        }
        update(after)
    }

    private fun copyHovered(): Boolean {
        if (!GsmMod.skyBlock.inSkyBlock) return false
        val client = Minecraft.getInstance()
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return false
        val stack = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`()?.item?.takeUnless { it.isEmpty } ?: return false
        val metadata = SkyBlockItemUtil.metadata(stack)
        val listed = if (MarketOverlayLogic.menu(screen.title.string) != null) MarketOverlayLogic.auctionPrice(metadata.lore)?.coins else null
        val snapshot = GsmMod.prices.currentSnapshot()
        val price = listed ?: metadata.marketId?.let { id -> (snapshot.lowestBinQuote(id) ?: snapshot.unitPrice(id))?.times(stack.count) }
        val underbid = price?.let(AuctionHelpersLogic::underbid)
        if (underbid == null) {
            ClientFeedback.sendActionbar("no price for this item")
            return true
        }
        pendingUnderbid = underbid
        copy(client, underbid)
        return true
    }

    private fun copy(client: Minecraft, underbid: Long) {
        client.keyboardHandler.setClipboard(underbid.toString())
        ClientFeedback.sendClientMessage("copied ${coins.format(underbid)}")
    }

    private fun fillSign(client: Minecraft, screen: AbstractSignEditScreen) {
        val underbid = pendingUnderbid ?: return
        val lines = (screen as AbstractSignEditScreenAccess).`gsm$getMessages`().toList()
        if (!AuctionHelpersLogic.isPriceSign(lines) || lines[0].isNotBlank()) return
        client.execute {
            underbid.toString().forEach { screen.charTyped(CharacterEvent(it.code)) }
        }
        pendingUnderbid = null
    }

    private fun hudLines(): List<String> {
        val now = System.currentTimeMillis()
        return current().take(maxLines.value.toInt()).map { AuctionHelpersLogic.hudLine(it, now) }
    }
}
