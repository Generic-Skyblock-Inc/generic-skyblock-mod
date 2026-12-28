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
import dev.gsm.features.inventory.ContainerSearch
import dev.gsm.features.inventory.ProfileScoped
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.mixin.AbstractSignEditScreenAccess
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.InputUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.formatInteger
import kotlinx.serialization.builtins.ListSerializer
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.sounds.SoundEvents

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
    private const val UPGRADED_VALUE_RATIO = 1.25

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
    private val showHud = toggle("show_hud", "Auctions HUD", true)
    private val display = hud("hud", "Your Auctions", HudBounds(x = 8f, y = 104f),
        listOf("Hyperion 950M 11h 4m", "Wither Relic 12.5M sold"), toggle = showHud)
    private val maxLines = slider("max_lines", "Max Lines", 8.0, 1.0..20.0, visibleWhen = { showHud.value })

    private val profiles = ProfileScoped.tracked("auctions") { uuid, profile ->
        val path = GsmPaths.default.run { profileFile(uuid.toString(), profile, "auctions", "auctions", resolveFile(auctionsFile)) }
        EconomyValue(path, ListSerializer(OwnAuction.serializer()), emptyList())
    }
    private var createBinItem: Triple<String, Int, String?>? = null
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

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        when (val change = AuctionHelpersLogic.parseChat(event.plain)) {
            is AuctionHelpersLogic.ChatUpdate.Sold -> {
                profiles.writable?.let { it.update(AuctionHelpersLogic.markSold(it.current, change)) }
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
        val metadata = SkyBlockItemUtil.metadata(stack)
        val priceId = metadata.priceId ?: return clearPrice()
        val key = Triple(priceId, stack.count, metadata.uuid)
        if (key == createBinItem) return
        clearPrice()
        val snapshot = GsmMod.prices.currentSnapshot()
        val unit = snapshot.lowestBinQuote(priceId) ?: snapshot.unitPrice(priceId) ?: return
        val baseTotal = unit * stack.count
        val estimated = if (stack.count == 1) {
            ItemValueTooltip.estimate(stack, metadata)?.total?.takeIf { it.isFinite() && it > 0.0 }
        } else null
        val upgraded = estimated?.takeIf { it > baseTotal * UPGRADED_VALUE_RATIO }
        val underbid = computeUnderbid(upgraded ?: baseTotal) ?: return
        createBinItem = key
        if (upgraded != null) {
            ClientFeedback.sendClientMessage(
                "upgraded item worth ~${formatCoins(upgraded)} (base lbin ${formatCoins(baseTotal)}), skipped sign autofill",
            )
            if (autoCopyUnderbid.value) copy(client, underbid)
            return
        }
        pendingUnderbid = underbid
        if (autoCopyUnderbid.value) copy(client, underbid)
    }

    private fun readManageAuctions(screen: AbstractContainerScreen<*>) {
        val auctions = profiles.writable ?: return
        val slots = screen.chestSlots().filter { it.isActive && it.hasItem() }
        if (slots.isEmpty()) return
        val now = System.currentTimeMillis()
        val parsed = slots.mapNotNull { slot ->
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            AuctionHelpersLogic.parseOwnAuction(metadata.displayName, metadata.lore, now, metadata.marketId ?: metadata.id)
        }
        auctions.update(parsed)
    }

    private fun checkExpired() {
        val auctions = profiles.writable ?: return
        val before = auctions.current
        val after = AuctionHelpersLogic.expire(before, System.currentTimeMillis())
        if (after == before) return
        if (expiredAlert.value) {
            after.filterIndexed { index, auction -> auction.status == AuctionStatus.EXPIRED && before[index].status != AuctionStatus.EXPIRED }
                .forEach { PopupManager.banner("auction expired", it.item, EXPIRED_COLOR, tag = "auction_expired") }
        }
        auctions.update(after)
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
        val basePrice = listed ?: metadata.priceId?.let { id -> (snapshot.lowestBinQuote(id) ?: snapshot.unitPrice(id))?.times(stack.count) }
        val estimated = if (listed == null && stack.count == 1) {
            ItemValueTooltip.estimate(stack, metadata)?.total?.takeIf { it.isFinite() && it > 0.0 }
        } else null
        val price = if (estimated != null && basePrice != null && estimated > basePrice * UPGRADED_VALUE_RATIO) estimated else basePrice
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
        ClientFeedback.sendClientMessage("copied ${formatInteger(underbid)}")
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
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val now = System.currentTimeMillis()
        return profiles.current?.current.orEmpty().take(maxLines.value.toInt()).map { AuctionHelpersLogic.hudLine(it, now) }
    }
}
