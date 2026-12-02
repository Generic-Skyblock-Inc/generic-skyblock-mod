package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.MarketOverlayLogic.Menu
import dev.gsm.util.chestSlots
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.highlightSlot
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.Slot
import java.lang.ref.WeakReference

@GsmFeature
internal object MarketOverlay : Feature(
    "market_overlay", "AH & Bazaar Overlays", "highlights auctions and orders with market values", Category.ECONOMY,
    defaultEnabled = true,
) {
    private val highlightAhDeals = group("auctions") { toggle("highlight_ah_deals", "highlight auction deals", true) }
    private val underpricedThresholdPct = group("auctions") {
        slider("underpriced_threshold_pct", "underpriced threshold (%)", 10.0, 5.0..50.0)
    }
    private val overpricedThresholdPct = group("auctions") {
        slider("overpriced_threshold_pct", "overpriced threshold (%)", 20.0, 10.0..100.0)
    }
    private val highlightOrders = toggle("highlight_orders", "highlight order status", true)
    private val showFlipMarginTooltip = group("tooltips") { toggle("show_flip_margin_tooltip", "show price differences", true) }
    private val showStackValuesTooltip = group("tooltips") { toggle("show_stack_values_tooltip", "show stack values", true) }
    private val showUnitPriceTooltip = group("tooltips") { toggle("show_unit_price_tooltip", "show price per unit", true) }
    private val cache = MarketOverlayLogic.Cache()
    private var currentScreen = WeakReference<AbstractContainerScreen<*>>(null)
    private val screenTitle = { checkNotNull(currentScreen.get()).title.string }
    private var overlaySettings: MarketOverlayLogic.Settings? = null

    init {
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::render)
        listen<TooltipEvent>(GsmMod.events, handler = ::tooltip)
    }

    private fun prepare(screen: AbstractContainerScreen<*>): Menu? {
        if (currentScreen.get() !== screen) currentScreen = WeakReference(screen)
        val showDeals = highlightAhDeals.value
        val underpriced = underpricedThresholdPct.value
        val overpriced = overpricedThresholdPct.value
        val showOrders = highlightOrders.value
        val showSpread = showFlipMarginTooltip.value
        val showStackValues = showStackValuesTooltip.value
        val showUnitPrice = showUnitPriceTooltip.value
        val previous = overlaySettings
        val current = if (previous == null || previous.highlightDeals != showDeals || previous.underpricedPct != underpriced ||
            previous.overpricedPct != overpriced || previous.highlightOrders != showOrders ||
            previous.showSpread != showSpread || previous.showStackValues != showStackValues ||
            previous.showUnitPrice != showUnitPrice
        ) {
            MarketOverlayLogic.Settings(showDeals, underpriced, overpriced, showOrders, showSpread, showStackValues, showUnitPrice)
                .also { overlaySettings = it }
        } else previous
        return cache.prepare(screen, GsmMod.prices.currentSnapshot(), current, screenTitle)
    }

    fun listingHighlight(screen: AbstractContainerScreen<*>, slot: Int): MarketOverlayLogic.Highlight? {
        if (!enabled || !highlightAhDeals.value || prepare(screen) != Menu.AUCTION) return null
        return analysis(screen.menu.getSlot(slot)).highlight
    }

    private fun render(event: ContainerRenderEvent) {
        val menu = prepare(event.screen) ?: return
        when (menu) {
            Menu.AUCTION -> if (!highlightAhDeals.value) return
            Menu.MANAGE_AUCTIONS, Menu.BAZAAR -> if (!highlightOrders.value) return
        }
        val chest = event.screen.menu as? ChestMenu ?: return
        for (index in 0 until chest.rowCount * 9) {
            val slot = chest.slots[index]
            if (!slot.isActive || !slot.hasItem()) continue
            val highlight = analysis(slot).highlight ?: continue
            event.highlightSlot(slot, highlight.color)
            val stacked = slot.item.count > 1
            val x = slotScreenX(event.screen, slot)
            val y = slotScreenY(event.screen, slot) + if (stacked) 0 else 6
            drawFittedSlotBadge(event.graphics, x, y, highlight.badge, -1, if (stacked) 0.75f else 1f)
        }
    }

    private fun tooltip(event: TooltipEvent) {
        if (!showFlipMarginTooltip.value && !showStackValuesTooltip.value && !showUnitPriceTooltip.value) return
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        if (prepare(screen) == null) return
        val slot = screen.chestSlots().firstOrNull { it.isActive && it.item === event.stack } ?: return
        for (line in analysis(slot).tooltip) {
            event.lines.add(Component.literal(line).withStyle(ChatFormatting.GRAY))
        }
    }

    private fun analysis(slot: Slot): MarketOverlayLogic.SlotAnalysis {
        val stack = slot.item
        return cache.analysis(slot.index, SkyBlockItemUtil.metadata(stack), stack.count, stack.maxStackSize)
    }
}
