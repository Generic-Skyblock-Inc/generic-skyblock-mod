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
import net.minecraft.world.item.ItemStack
import java.lang.ref.WeakReference

@GsmFeature
internal object MarketOverlay : Feature(
    "market_overlay", "AH and Bazaar Highlights", "highlights auctions and orders with market values", Category.ECONOMY,
    defaultEnabled = true,
) {
    private const val BADGE_SCALE = 0.7f

    private val highlightAhDeals = group("Auctions") { toggle("highlight_ah_deals", "Highlight Auction Deals", true) }
    private val underpricedThresholdPct = group("Auctions") {
        slider("underpriced_threshold_pct", "Underpriced Threshold (%)", 10.0, 5.0..50.0, visibleWhen = { highlightAhDeals.value })
    }
    private val overpricedThresholdPct = group("Auctions") {
        slider("overpriced_threshold_pct", "Overpriced Threshold (%)", 20.0, 10.0..100.0, visibleWhen = { highlightAhDeals.value })
    }
    private val highlightOrders = toggle("highlight_orders", "Highlight Order Status", true)
    private val ownOrdersOnly = toggle("own_orders_only", "Only Your Orders", visibleWhen = { highlightOrders.value })
        .describedAs("skip highlighting coop members auctions and bazaar orders")
    private val showFlipMarginTooltip = group("Tooltips") { toggle("show_flip_margin_tooltip", "Show Price Differences", true) }
    private val showStackValuesTooltip = group("Tooltips") { toggle("show_stack_values_tooltip", "Show Stack Values", true) }
    private val showUnitPriceTooltip = group("Tooltips") { toggle("show_unit_price_tooltip", "Show Price per Unit", true) }
    private val itemValueText = group("Tooltips") {
        text("item_value_text", "Item Value Text", MarketOverlayLogic.DEFAULT_ITEM_VALUE_TEXT, visibleWhen = { showFlipMarginTooltip.value })
            .describedAs(PRICE_TEXT_HELP)
    }
    private val showValueBreakdownTooltip = group("Tooltips") {
        toggle("show_value_breakdown_tooltip", "Show Value Breakdown", visibleWhen = { showFlipMarginTooltip.value })
            .describedAs("what each upgrade on an auction item is worth")
    }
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
        val ownOnly = ownOrdersOnly.value
        val playerName = Minecraft.getInstance().player?.gameProfile?.name
        val showSpread = showFlipMarginTooltip.value
        val showStackValues = showStackValuesTooltip.value
        val showUnitPrice = showUnitPriceTooltip.value
        val showValueBreakdown = showValueBreakdownTooltip.value
        val valueText = itemValueText.value
        val previous = overlaySettings
        val current = if (previous == null || previous.highlightDeals != showDeals || previous.underpricedPct != underpriced ||
            previous.overpricedPct != overpriced || previous.highlightOrders != showOrders ||
            previous.ownOrdersOnly != ownOnly || previous.playerName != playerName ||
            previous.showSpread != showSpread || previous.showStackValues != showStackValues ||
            previous.showUnitPrice != showUnitPrice || previous.showValueBreakdown != showValueBreakdown ||
            previous.itemValueText != valueText
        ) {
            MarketOverlayLogic.Settings(
                showDeals, underpriced, overpriced, showOrders, showSpread, showStackValues, showUnitPrice, showValueBreakdown,
                ownOrdersOnly = ownOnly, playerName = playerName, itemValueText = valueText,
            )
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
            drawFittedSlotBadge(event.graphics, slotScreenX(event.screen, slot), slotScreenY(event.screen, slot), highlight.badge, -1, BADGE_SCALE)
        }
    }

    fun showsItemValue(stack: ItemStack): Boolean = enabled && hoveredAnalysis(stack)?.showsItemValue == true

    private fun hoveredAnalysis(stack: ItemStack): MarketOverlayLogic.SlotAnalysis? {
        if (!showFlipMarginTooltip.value && !showStackValuesTooltip.value && !showUnitPriceTooltip.value) return null
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return null
        if (prepare(screen) == null) return null
        val slot = screen.chestSlots().firstOrNull { it.isActive && it.item === stack } ?: return null
        return analysis(slot)
    }

    private fun tooltip(event: TooltipEvent) {
        val lines = hoveredAnalysis(event.stack)?.tooltip?.takeIf { it.isNotEmpty() } ?: return
        event.lines.add(Component.empty())
        for (line in lines) {
            val text = Component.empty()
            for (span in line.spans) text.append(component(span))
            event.lines.add(text)
        }
    }

    private fun component(span: MarketOverlayLogic.TooltipSpan): Component {
        val color = when (span.tone) {
            MarketOverlayLogic.Tone.LABEL -> ChatFormatting.GRAY
            MarketOverlayLogic.Tone.COINS -> ChatFormatting.GOLD
            MarketOverlayLogic.Tone.CHEAPER -> ChatFormatting.GREEN
            MarketOverlayLogic.Tone.PRICIER -> ChatFormatting.RED
            MarketOverlayLogic.Tone.MUTED -> ChatFormatting.DARK_GRAY
            MarketOverlayLogic.Tone.FORMATTED -> return formattedLine(span.text)
        }
        return Component.literal(span.text).withStyle(color)
    }

    private fun analysis(slot: Slot): MarketOverlayLogic.SlotAnalysis {
        val stack = slot.item
        val item = SkyBlockItemUtil.metadata(stack)
        return cache.analysis(
            slot.index,
            item,
            stack.count,
            stack.maxStackSize,
            upgradedValue = {
                ItemValueTooltip.upgradedValue(stack, item)?.let { value ->
                    MarketOverlayLogic.ItemValue(value.coins, value.breakdown.map { (text, coins) -> MarketOverlayLogic.breakdownLine(text, coins) })
                }
            },
            isLiveOutdated = BazaarOrderTracker::isOutdatedOrder,
        )
    }
}
