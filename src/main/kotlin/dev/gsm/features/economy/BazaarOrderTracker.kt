package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.data.PriceService.Snapshot
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.BazaarOrderTrackerLogic.Order
import dev.gsm.features.economy.BazaarOrderTrackerLogic.OrderKey
import dev.gsm.features.economy.BazaarOrderTrackerLogic.OrderType
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.chestSlots
import kotlinx.serialization.builtins.ListSerializer
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object BazaarOrderTracker : Feature(
    "bazaar_order_tracker", "Bazaar Order Tracker", "tracks your buy orders and sell offers", Category.ECONOMY,
) {
    private const val MENU_READ_INTERVAL = 10
    private const val FILLED_COLOR = 0xFF55FF55.toInt()
    private const val OUTDATED_COLOR = 0xFFFFAA00.toInt()

    private val display = hud("hud", "Bazaar Orders", HudBounds(x = 8f, y = 66f),
        listOf("buy 640x Enchanted Coal 19.3 outbid", "sell 64x Enchanted Iron 412.5 filled"))
    private val maxLines = slider("max_lines", "Max Lines", 10.0, 1.0..30.0)
    private val outbidAlert = toggle("outbid_alert", "Outbid Alert", true)
    private val filledAlert = toggle("filled_alert", "Filled Alert", true)

    private val store by lazy {
        EconomyStore(
            { with(GsmPaths.default) { resolveFile(bazaarOrdersFile) } },
            ListSerializer(Order.serializer()),
            emptyList(),
        )
    }
    private var orders: List<Order>? = null
    private var alerted = emptySet<OrderKey>()
    private var checkedSnapshot = -1L
    private var ticks = 0

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events) { event -> tick(event.client) }
        HudManager.registerLineHud(this, display, title = "Bazaar Orders", preview = ::previewLines, lines = ::hudLines)
    }

    private fun current(): List<Order> = orders ?: store.load().also { orders = it }

    private fun update(next: List<Order>) {
        if (next == orders) return
        orders = next
        store.save(next)
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        val change = BazaarOrderTrackerLogic.parseChat(event.plain) ?: return
        update(BazaarOrderTrackerLogic.apply(current(), change))
        if (change is BazaarOrderTrackerLogic.ChatUpdate.Filled && filledAlert.value) {
            PopupManager.banner("order filled", change.product, FILLED_COLOR, sound = SoundEvents.EXPERIENCE_ORB_PICKUP, tag = "bazaar_filled")
        }
    }

    private fun tick(client: Minecraft) {
        if (++ticks % MENU_READ_INTERVAL == 0) readMenu(client)
        val snapshot = GsmMod.prices.currentSnapshot()
        if (snapshot.snapshotVersion == checkedSnapshot) return
        checkedSnapshot = snapshot.snapshotVersion
        checkOutdated(snapshot)
    }

    private fun readMenu(client: Minecraft) {
        val screen = client.gui.screen() as? AbstractContainerScreen<*> ?: return
        if (!BazaarOrderTrackerLogic.isOrdersMenu(screen.title.string)) return
        val slots = screen.chestSlots()
        if (slots.none { it.hasItem() }) return
        val playerName = client.player?.gameProfile?.name()
        val parsed = slots.filter { it.isActive && it.hasItem() }.mapNotNull { slot ->
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            BazaarOrderTrackerLogic.parseOrder(metadata.displayName, metadata.lore, playerName)
        }
        update(parsed)
        checkOutdated(GsmMod.prices.currentSnapshot())
    }

    private fun checkOutdated(snapshot: Snapshot) {
        val outdated = current().filter { BazaarOrderTrackerLogic.isOutdated(it, quote(snapshot, it)) }
        val keys = outdated.mapTo(HashSet()) { it.key }
        if (outbidAlert.value) {
            val fresh = outdated.filter { it.key !in alerted }
            if (fresh.isNotEmpty()) {
                val title = if (fresh.size == 1) BazaarOrderTrackerLogic.alertText(fresh.first()) else "${fresh.size} orders outdated"
                PopupManager.banner(title, "", OUTDATED_COLOR, sound = SoundEvents.NOTE_BLOCK_PLING.value(), tag = "bazaar_outdated")
                fresh.forEach { ClientFeedback.sendClientMessage(BazaarOrderTrackerLogic.alertText(it)) }
            }
        }
        alerted = keys
    }

    private fun quote(snapshot: Snapshot, order: Order) =
        SkyBlockNumbers.candidateMarketIds(order.product).firstNotNullOfOrNull(snapshot.bazaar::get)

    private fun previewLines(): List<HudLine> = listOf(
        BazaarOrderTrackerLogic.hudLine(Order(OrderType.BUY, "Enchanted Coal", 640, 19.3), outdated = true),
        BazaarOrderTrackerLogic.hudLine(Order(OrderType.SELL, "Enchanted Iron", 64, 412.5, full = true), outdated = false),
    )

    private fun hudLines(): List<HudLine> {
        val snapshot = GsmMod.prices.currentSnapshot()
        return current().take(maxLines.value.toInt()).map { order ->
            BazaarOrderTrackerLogic.hudLine(order, BazaarOrderTrackerLogic.isOutdated(order, quote(snapshot, order)))
        }
    }
}
