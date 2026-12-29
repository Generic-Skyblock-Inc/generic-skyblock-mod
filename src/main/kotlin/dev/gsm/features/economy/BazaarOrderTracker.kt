package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.data.PriceService.Snapshot
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.BazaarOrderTrackerLogic.Order
import dev.gsm.features.economy.BazaarOrderTrackerLogic.OrderKey
import dev.gsm.features.economy.BazaarOrderTrackerLogic.OrderType
import dev.gsm.features.inventory.ProfileScoped
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.chestSlots
import kotlinx.serialization.builtins.ListSerializer
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object BazaarOrderTracker : Feature(
    "bazaar_order_tracker", "Bazaar Order Tracker", "tracks your buy orders and sell offers", Category.ECONOMY,
) {
    private const val MENU_READ_INTERVAL = 10
    private const val FILLED_COLOR = 0xFF55FF55.toInt()
    private const val OUTDATED_COLOR = 0xFFFFAA00.toInt()

    private val showHud = toggle("show_hud", "Orders HUD", true)
    private val display = hud("hud", "Bazaar Orders", HudBounds(x = 8f, y = 66f),
        listOf("Buy 640x Enchanted Coal 19.3 outbid", "Sell 64x Enchanted Iron 412.5 filled"), toggle = showHud)
    private val maxLines = slider("max_lines", "Max Lines", 10.0, 1.0..30.0, visibleWhen = { showHud.value })
    private val outbidAlert = toggle("outbid_alert", "Outbid Alert", true)
    private val filledAlert = toggle("filled_alert", "Filled Alert", true)

    private val profiles = ProfileScoped.tracked("bazaar orders") { uuid, profile ->
        val path = GsmPaths.default.run { profileFile(uuid.toString(), profile, "bazaar-orders", "bazaar-orders", resolveFile(bazaarOrdersFile)) }
        EconomyValue(path, ListSerializer(Order.serializer()), emptyList())
    }
    private val alerts = OutdatedAlerts()
    private val sellMultipliers = mutableMapOf<String, Double>()
    private var checked: Pair<String?, Long>? = null
    private var ticks = 0

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events) { event -> tick(event.client) }
        GsmMod.events.subscribe<ServerDisconnectEvent> {
            alerts.clear()
            sellMultipliers.clear()
        }
        HudManager.registerLineHud(this, display, title = "Bazaar Orders", preview = ::previewLines, lines = ::hudLines)
    }

    private fun current(): List<Order> = profiles.current?.current.orEmpty()

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        val change = BazaarOrderTrackerLogic.parseChat(event.plain) ?: return
        profiles.writable?.let {
            val profile = profiles.key ?: return@let
            if (change is BazaarOrderTrackerLogic.ChatUpdate.Claimed && change.sellMultiplier != null) {
                sellMultipliers[profile] = change.sellMultiplier
            }
            it.update(BazaarOrderTrackerLogic.apply(it.current, change, sellMultipliers[profile]))
            if (change is BazaarOrderTrackerLogic.ChatUpdate.Setup) alerts.confirm(profiles.key, it.current.takeLast(1))
        }
        if (change is BazaarOrderTrackerLogic.ChatUpdate.Filled && filledAlert.value) {
            PopupManager.banner("order filled", change.product, FILLED_COLOR, sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "bazaar_filled")
        }
    }

    private fun tick(client: Minecraft) {
        if (++ticks % MENU_READ_INTERVAL == 0) readMenu(client)
        val snapshot = GsmMod.prices.currentSnapshot()
        val check = profiles.key to snapshot.snapshotVersion
        if (check == checked) return
        checked = check
        checkOutdated(snapshot)
    }

    private fun readMenu(client: Minecraft) {
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        if (!BazaarOrderTrackerLogic.isOrdersMenu(screen.title.string)) return
        val orders = profiles.writable ?: return
        val slots = screen.chestSlots()
        if (slots.none { it.hasItem() }) return
        val playerName = client.player?.gameProfile?.name()
        val parsed = slots.filter { it.isActive && it.hasItem() }.mapNotNull { slot ->
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            BazaarOrderTrackerLogic.parseOrder(metadata.displayName, metadata.lore, playerName)
        }
        orders.update(parsed)
        alerts.confirm(profiles.key, parsed)
        checkOutdated(GsmMod.prices.currentSnapshot())
    }

    internal fun isOutdatedOrder(itemName: String, isBuy: Boolean, unitPrice: Double): Boolean {
        val snapshot = GsmMod.prices.currentSnapshot()
        val quote = SkyBlockNumbers.candidateMarketIds(itemName).firstNotNullOfOrNull(snapshot.bazaar::get) ?: return false
        val type = if (isBuy) OrderType.BUY else OrderType.SELL
        return BazaarOrderTrackerLogic.isOutdated(type, unitPrice, quote)
    }

    private fun checkOutdated(snapshot: Snapshot) {
        val profile = profiles.key ?: return
        val fresh = alerts.fresh(profile, current().filter { isOutdated(snapshot, it) })
        if (outbidAlert.value && fresh.isNotEmpty()) {
            val single = fresh.singleOrNull()
            val title = single?.let(BazaarOrderTrackerLogic::alertTitle) ?: "${fresh.size} orders outdated"
            val detail = single?.let { BazaarOrderTrackerLogic.alertDetail(it, quote(snapshot, it)) }.orEmpty()
            PopupManager.banner(title, detail, OUTDATED_COLOR, sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "bazaar_outdated")
            fresh.forEach { sendOutdatedAlert(it, snapshot) }
        }
    }

    private fun sendOutdatedAlert(order: Order, snapshot: Snapshot) {
        val text = BazaarOrderTrackerLogic.alertText(order, quote(snapshot, order))
        val link = Component.literal(" [Manage Orders]").withStyle { style ->
            style.withColor(ChatFormatting.YELLOW)
                .withClickEvent(ClickEvent.RunCommand("/managebazaarorders"))
                .withHoverEvent(HoverEvent.ShowText(Component.literal("click to run /managebazaarorders")))
        }
        ClientFeedback.sendComponent(ClientFeedback.chatMessage(text).append(link))
    }

    private fun isOutdated(snapshot: Snapshot, order: Order) =
        alerts.isConfirmed(profiles.key, order) && BazaarOrderTrackerLogic.isOutdated(order, quote(snapshot, order))

    private fun quote(snapshot: Snapshot, order: Order) =
        SkyBlockNumbers.candidateMarketIds(order.product).firstNotNullOfOrNull(snapshot.bazaar::get)

    private fun previewLines(): List<HudLine> = listOf(
        BazaarOrderTrackerLogic.hudLine(Order(OrderType.BUY, "Enchanted Coal", 640, 19.3), outdated = true),
        BazaarOrderTrackerLogic.hudLine(Order(OrderType.SELL, "Enchanted Iron", 64, 412.5, full = true), outdated = false),
    )

    private fun hudLines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock) return emptyList()
        val snapshot = GsmMod.prices.currentSnapshot()
        return current().take(maxLines.value.toInt()).map { order ->
            BazaarOrderTrackerLogic.hudLine(order, isOutdated(snapshot, order))
        }
    }
}

internal class OutdatedAlerts {
    private var profile: String? = null
    private val confirmed = HashSet<OrderKey>()
    private var alerted = emptySet<OrderKey>()

    fun confirm(profile: String?, orders: List<Order>) {
        follow(profile)
        orders.mapTo(confirmed) { it.key }
    }

    fun isConfirmed(profile: String?, order: Order): Boolean = profile == this.profile && order.key in confirmed

    fun fresh(profile: String?, outdated: List<Order>): List<Order> {
        follow(profile)
        val fresh = outdated.filter { it.key !in alerted }
        alerted = outdated.mapTo(HashSet()) { it.key }
        return fresh
    }

    fun clear() = follow(null)

    private fun follow(profile: String?) {
        if (profile == this.profile) return
        this.profile = profile
        confirmed.clear()
        alerted = emptySet()
    }
}
