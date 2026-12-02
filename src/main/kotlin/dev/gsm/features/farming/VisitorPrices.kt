package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.farming.GardenSuiteLogic.Recommendation
import dev.gsm.features.farming.GardenSuiteLogic.VisitorOffer
import dev.gsm.features.farming.GardenSuiteLogic.VisitorPricing
import dev.gsm.features.farming.GardenSuiteLogic.VisitorValue
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.hud.HudText
import dev.gsm.util.chestSlots
import dev.gsm.util.drawOverlayPanel
import dev.gsm.util.formatCoins
import dev.gsm.util.highlightSlot
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import java.text.NumberFormat
import java.util.Locale

@GsmFeature
internal object VisitorPrices : Feature(
    "visitor_prices", "Visitor Offer Prices", "visitor offer profit panel and accept advice",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN), defaultEnabled = true,
) {
    private val maxCoinsPerCopper = slider(
        "max_coins_per_copper", "max coins per copper",
        GardenSuiteLogic.DEFAULT_MAX_COINS_PER_COPPER, 1_000.0..25_000.0,
    )
    private val copperValueCoins = slider(
        "copper_value_coins", "coins per copper",
        GardenSuiteLogic.DEFAULT_COPPER_VALUE, 1_000.0..15_000.0,
    )
    private val rareRewardWarning = toggle("rare_reward_warning", "rare reward warning", true)

    private data class OfferOverlay(
        val recommendation: Recommendation?,
        val lines: List<Component>,
        val width: Int,
        val height: Int,
    )
    private data class OfferRow(val text: String, val color: Int)

    private val amounts = NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 2 }
    private val offers = GardenSuiteLogic.VisitorOverlayCache(::buildOfferOverlay)

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            updateOffer(event.client.gui.screen() as? AbstractContainerScreen<*>)
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderOffer)
        listen<TooltipEvent>(GsmMod.events, handler = ::offerTooltip)
        GsmMod.events.subscribe<WorldChangeEvent> { offers.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { offers.clear() }
    }

    override fun onDisable() = offers.clear()

    private fun updateOffer(screen: AbstractContainerScreen<*>?) {
        if (screen == null) {
            offers.clear()
            return
        }
        val slots = screen.chestSlots()
        val head = slots.getOrNull(GardenSuiteLogic.VISITOR_HEAD_SLOT)?.item ?: ItemStack.EMPTY
        val accept = slots.getOrNull(GardenSuiteLogic.ACCEPT_OFFER_SLOT)?.takeIf { it.isActive }?.item ?: ItemStack.EMPTY
        val pricing = VisitorPricing(copperValueCoins.value, maxCoinsPerCopper.value)
        offers.update(screen, head, accept, GsmMod.prices.currentSnapshot(), pricing, warnRareRewards = rareRewardWarning.value)
    }

    private fun renderOffer(event: ContainerRenderEvent) {
        val slots = event.screen.chestSlots()
        val accept = slots.getOrNull(GardenSuiteLogic.ACCEPT_OFFER_SLOT)?.takeIf { it.isActive } ?: return
        val head = slots.getOrNull(GardenSuiteLogic.VISITOR_HEAD_SLOT)?.item ?: return
        val overlay = offers.get(event.screen, head, accept.item) ?: return
        overlay.recommendation?.let {
            val color = if (it == Recommendation.ACCEPT) HudText.GREEN else HudText.RED
            event.highlightSlot(accept, color and 0xFFFFFF)
        }
        val graphics = event.graphics
        val bounds = event.screen as AbstractContainerScreenAccess
        val guiWidth = graphics.guiWidth()
        val guiHeight = graphics.guiHeight()
        val panelWidth = overlay.width
        val panelHeight = overlay.height
        val left = bounds.`gsm$getLeftPos`()
        val right = left + bounds.`gsm$getImageWidth`()
        val leftRoom = left - PANEL_GAP - PANEL_MARGIN
        val rightRoom = guiWidth - right - PANEL_GAP - PANEL_MARGIN
        val room = maxOf(leftRoom, rightRoom)
        val beside = room >= minOf(panelWidth, MIN_SIDE_WIDTH)
        val availableWidth = if (beside) room else guiWidth - 2 * PANEL_MARGIN
        if (availableWidth <= 0 || guiHeight <= 2 * PANEL_MARGIN) return
        val scale = minOf(1f, availableWidth.toFloat() / panelWidth, (guiHeight - 2 * PANEL_MARGIN).toFloat() / panelHeight)
        val width = panelWidth * scale
        val x = when {
            !beside -> guiWidth - PANEL_MARGIN - width
            rightRoom >= panelWidth || rightRoom >= leftRoom -> (right + PANEL_GAP).toFloat()
            else -> left - PANEL_GAP - width
        }
        val y = if (beside) bounds.`gsm$getTopPos`().toFloat()
            .coerceIn(PANEL_MARGIN.toFloat(), (guiHeight - PANEL_MARGIN - panelHeight * scale).coerceAtLeast(PANEL_MARGIN.toFloat()))
            else PANEL_MARGIN.toFloat()
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(x, y)
            pose.scale(scale, scale)
            drawOverlayPanel(graphics, 0, 0, panelWidth, overlay.lines, PANEL_BORDER, 0xF2)
        } finally {
            pose.popMatrix()
        }
    }

    private fun offerTooltip(event: TooltipEvent) {
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        val slots = screen.chestSlots()
        val accept = slots.getOrNull(GardenSuiteLogic.ACCEPT_OFFER_SLOT)?.takeIf { it.isActive && it.item === event.stack } ?: return
        val head = slots.getOrNull(GardenSuiteLogic.VISITOR_HEAD_SLOT)?.item ?: return
        val overlay = offers.get(screen, head, accept.item) ?: return
        event.lines.add(Component.empty())
        event.lines.addAll(overlay.lines)
    }

    private fun buildOfferOverlay(offer: VisitorOffer, value: VisitorValue): OfferOverlay {
        val font = Minecraft.getInstance().font
        val rows = listOf(OfferRow(OFFER_TITLE, HudText.AQUA)) + offerRows(offer, value)
        val lines = rows.map { Component.literal(it.text).withColor(it.color and 0xFFFFFF) }
        val width = lines.maxOf(font::width) + 2 * PANEL_PADDING
        val height = 2 * PANEL_PADDING + lines.size * (font.lineHeight + 2) - 2
        return OfferOverlay(value.recommendation, lines, width, height)
    }

    private fun offerRows(offer: VisitorOffer, value: VisitorValue): List<OfferRow> = buildList {
        if (rareRewardWarning.value) {
            for (reward in GardenSuiteLogic.rareRewards(offer)) add(OfferRow("rare reward: ${reward.name}", RARE_REWARD_COLOR))
        }
        for ((item, cost) in value.items) {
            val quantity = if (item.count == 1L) "" else " ×${amounts.format(item.count)}"
            add(OfferRow("${item.name}$quantity: ${coins(cost)}", HudText.GRAY))
        }
        add(OfferRow("Total cost: ${coins(value.totalCost)}", HudText.WHITE))
        add(OfferRow("Copper: ${amounts.format(offer.rewards.copper)} (${coins(value.copperValue)})", HudText.YELLOW))
        add(OfferRow("Coins/copper: ${value.coinsPerCopper?.let(::formatCoins) ?: "-"}", HudText.WHITE))
        if (value.bonusValue > 0) add(OfferRow("Bonus value: ${coins(value.bonusValue)}", HudText.WHITE))
        if (value.unpricedRewards.isNotEmpty()) {
            add(OfferRow("Unpriced rewards: ${value.unpricedRewards.size}", HudText.YELLOW))
        }
        val net = value.net
        if (net != null) {
            val label = if (net >= 0) "Est. profit" else "Est. loss"
            val amount = if (net >= 0) net else -net
            add(OfferRow("$label: ${coins(amount)}", if (net >= 0) HudText.GREEN else HudText.RED))
        }
        when (value.recommendation) {
            Recommendation.ACCEPT -> {
                val reason = if (net != null && net < 0) ", copper target met" else ""
                add(OfferRow("ACCEPT$reason", HudText.GREEN))
            }
            Recommendation.DECLINE -> add(OfferRow("DECLINE", HudText.RED))
            null -> add(OfferRow("Price unavailable", HudText.YELLOW))
        }
    }

    private fun coins(amount: Double?): String = amount?.let { "${formatCoins(it)} coins" } ?: "-"

    private const val OFFER_TITLE = "Visitor offer"
    private const val PANEL_PADDING = 4
    private const val PANEL_GAP = 6
    private const val PANEL_MARGIN = 4
    private const val MIN_SIDE_WIDTH = 90
    private const val PANEL_BORDER = 0xFF475761.toInt()
    private const val RARE_REWARD_COLOR = 0xFFFFAA00.toInt()
}
