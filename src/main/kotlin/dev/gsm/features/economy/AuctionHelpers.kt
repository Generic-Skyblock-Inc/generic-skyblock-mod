package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.KeyPressEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.AuctionHelpersLogic.OwnAuction
import dev.gsm.features.economy.MarketOverlayLogic.AuctionStatus
import dev.gsm.features.economy.MarketOverlayLogic.Menu
import dev.gsm.features.render.ContainerSearch
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.mixin.AbstractSignEditScreenAccess
import dev.gsm.ui.hud.HudLine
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

@GsmFeature
internal object AuctionHelpers : Feature(
    "auction_helpers", "Your Auctions", "underbid copying, auction alerts and your auctions", Category.ECONOMY,
) {
    private const val CREATE_BIN_ITEM_SLOT = 13
    private const val MENU_READ_INTERVAL = 10
    private const val PREVIEW_ENDS_IN_MS = 39_840_000L
    private const val SOLD_COLOR = 0xFF55FF55.toInt()
    private const val OUTBID_COLOR = 0xFFFF5555.toInt()
    private const val EXPIRED_COLOR = 0xFFFFAA00.toInt()

    private val autoCopyUnderbid = group("Underbid") { toggle("auto_copy_underbid", "Copy Underbid Price", true) }
        .describedAs("copies lowest bin minus one for the auction item")
    private val undercutMode = group("Underbid") {
        dropdown("undercut_mode", "Undercut Mode", listOf("Minus 1 Coin", "Minus Percent"), "Minus 1 Coin")
    }
    private val undercutPercent = group("Underbid") {
        slider("undercut_percent", "Undercut (%)", 1.0, 0.1..25.0, visibleWhen = { undercutMode.value == "Minus Percent" })
    }
    private val copyKey = group("Underbid") { keybind("copy_underbid_key", "Copy Underbid Key") }
    private val fillPriceSign = group("Underbid") { toggle("fill_price_sign", "Fill Auction Price Sign", true) }
    private val outbidAlert = group("Alerts") { toggle("outbid_alert", "Outbid Alert", true) }
    private val soldAlert = group("Alerts") { toggle("sold_alert", "Sold Alert", true) }
    private val expiredAlert = group("Alerts") { toggle("expired_alert", "Expired Alert", true) }
    private val display = hud("hud", "Your Auctions", HudBounds(x = 8f, y = 104f),
        listOf("Hyperion 950M 11h 4m", "Wither Relic 12.5M sold"))
    private val maxLines = slider("max_lines", "Max Lines", 8.0, 1.0..20.0)

    private val store by lazy {
        EconomyStore(
            { with(GsmPaths.default) { resolveFile(auctionsFile) } },
            ListSerializer(OwnAuction.serializer()),
            emptyList(),
        )
    }
    private val coins = NumberFormat.getIntegerInstance(Locale.US)
    private var auctions: List<OwnAuction>? = null
    private var createBinItem: Pair<String, Int>? = null
    private var pendingUnderbid: Long? = null
    private var ticks = 0

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events) { event -> tick(event.client) }
        listen<KeyPressEvent>(GsmMod.events) { event ->
            if (!event.consumed && !ContainerSearch.screenTakesText() && InputUtil.matchesKey(copyKey.value, event.key) &&
                copyHovered()
            ) event.consume()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clearPrice() }
        ScreenEvents.AFTER_INIT.register { client, screen, _, _ ->
            if (screen is AbstractSignEditScreen && enabled && fillPriceSign.value && GsmMod.skyBlock.inSkyBlock) fillSign(client, screen)
            if (screen !is AbstractContainerScreen<*> || !AuctionHelpersLogic.isCreateBinMenu(screen.title.string)) clearPrice()
        }
        HudManager.registerLineHud(this, display, title = "Auctions", preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() = clearPrice()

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
        val stack = screen.chestSlots().getOrNull(CREATE_BIN_ITEM_SLOT)?.item?.takeUnless { it.isEmpty }
            ?: return clearPrice()
        val marketId = SkyBlockItemUtil.metadata(stack).marketId ?: return clearPrice()
        val key = marketId to stack.count
        if (key == createBinItem) return
        clearPrice()
        val unit = GsmMod.prices.currentSnapshot().let { it.lowestBinQuote(marketId) ?: it.unitPrice(marketId) } ?: return
        val underbid = computeUnderbid(unit * stack.count) ?: return
        createBinItem = key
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
        val listed = if (MarketOverlayLogic.menu(screen.title.string) in setOf(Menu.AUCTION, Menu.MANAGE_AUCTIONS)) {
            MarketOverlayLogic.auctionPrice(metadata.lore)?.coins
        } else null
        val snapshot = GsmMod.prices.currentSnapshot()
        val price = listed ?: metadata.marketId?.let { id -> (snapshot.lowestBinQuote(id) ?: snapshot.unitPrice(id))?.times(stack.count) }
        val underbid = price?.let(::computeUnderbid)
        if (underbid == null) {
            ClientFeedback.sendActionbar("no price for this item")
            return true
        }
        if (AuctionHelpersLogic.isCreateBinMenu(screen.title.string) &&
            screen.chestSlots().getOrNull(CREATE_BIN_ITEM_SLOT)?.item === stack
        ) pendingUnderbid = underbid
        copy(client, underbid)
        return true
    }

    private fun computeUnderbid(price: Double): Long? =
        if (undercutMode.value == "Minus Percent") AuctionHelpersLogic.underbid(price, undercutPercent.value)
        else AuctionHelpersLogic.underbid(price)

    private fun copy(client: Minecraft, underbid: Long) {
        client.keyboardHandler.setClipboard(underbid.toString())
        ClientFeedback.sendClientMessage("copied ${coins.format(underbid)}")
    }

    private fun fillSign(client: Minecraft, screen: AbstractSignEditScreen) {
        val underbid = pendingUnderbid ?: return
        val lines = (screen as AbstractSignEditScreenAccess).`gsm$getMessages`().toList()
        if (!AuctionHelpersLogic.isPriceSign(lines) || lines[0].isNotBlank()) return
        client.execute {
            if (client.gui.screen() !== screen || (screen as AbstractSignEditScreenAccess).`gsm$getMessages`()[0].isNotBlank()) return@execute
            underbid.toString().forEach { screen.charTyped(CharacterEvent(it.code)) }
        }
        pendingUnderbid = null
    }

    private fun clearPrice() {
        createBinItem = null
        pendingUnderbid = null
    }

    private fun previewLines(): List<HudLine> = listOf(
        AuctionHelpersLogic.hudLine(OwnAuction("Hyperion", 950_000_000.0, PREVIEW_ENDS_IN_MS, AuctionStatus.ACTIVE), 0L),
        AuctionHelpersLogic.hudLine(OwnAuction("Wither Relic", 12_500_000.0, null, AuctionStatus.SOLD), 0L),
    )

    private fun hudLines(): List<HudLine> {
        val now = System.currentTimeMillis()
        return current().take(maxLines.value.toInt()).map { AuctionHelpersLogic.hudLine(it, now) }
    }
}
