package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.Setting
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.features.farming.GardenSuiteLogic.Recommendation
import dev.gsm.features.farming.GardenSuiteLogic.VisitorItem
import dev.gsm.features.farming.GardenSuiteLogic.VisitorOffer
import dev.gsm.features.farming.GardenSuiteLogic.VisitorPricing
import dev.gsm.features.farming.GardenSuiteLogic.VisitorValue
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.chestSlots
import dev.gsm.util.drawOverlayPanel
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDecimal
import dev.gsm.util.highlightSlot
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack

internal class VisitorOfferPanel(
    private val maxCoinsPerCopper: Setting<Double>,
    private val copperValueCoins: Setting<Double>,
    private val rareRewardWarning: Setting<Boolean>,
) {
    private data class OfferOverlay(
        val recommendation: Recommendation?,
        val lines: List<Component>,
        val width: Int,
        val height: Int,
        val lineHeight: Int,
        val clickableItems: Map<Int, String>,
    )
    private data class OfferRow(val text: String, val color: Int, val item: VisitorItem? = null)
    private data class RenderedPanel(
        val screen: AbstractContainerScreen<*>,
        val x: Float,
        val y: Float,
        val width: Int,
        val scale: Float,
        val lineHeight: Int,
        val clickableItems: Map<Int, String>,
    ) {
        fun rowAt(mouseX: Double, mouseY: Double): Int? {
            if (scale <= 0f) return null
            val localX = (mouseX - x) / scale
            val localY = (mouseY - y) / scale
            if (localX < 0.0 || localX > width || localY < PANEL_PADDING) return null
            return ((localY - PANEL_PADDING) / lineHeight).toInt().takeIf { it in clickableItems }
        }
    }

    private val offers = GardenSuiteLogic.VisitorOverlayCache(::buildOfferOverlay)
    private var rendered: RenderedPanel? = null

    fun clear() {
        offers.clear()
        rendered = null
    }

    fun handleClick(screen: AbstractContainerScreen<*>, mouseX: Double, mouseY: Double): Boolean {
        val panel = rendered?.takeIf { it.screen === screen } ?: return false
        val index = panel.rowAt(mouseX, mouseY) ?: return false
        val itemName = panel.clickableItems[index] ?: return false
        ClientFeedback.sendServerCommand("bz $itemName")
        return true
    }

    fun update(screen: AbstractContainerScreen<*>?) {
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

    fun render(event: ContainerRenderEvent) {
        rendered = null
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
        val panel = RenderedPanel(event.screen, x, y, panelWidth, scale, overlay.lineHeight, overlay.clickableItems)
        rendered = panel
        val hoveredRow = panel.rowAt(event.mouseX.toDouble(), event.mouseY.toDouble())
        val font = Minecraft.getInstance().font
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(x, y)
            pose.scale(scale, scale)
            drawOverlayPanel(graphics, 0, 0, panelWidth, overlay.lines, PANEL_BORDER, 0xF2)
            if (hoveredRow != null) {
                val top = PANEL_PADDING + hoveredRow * overlay.lineHeight - 1
                graphics.fill(PANEL_PADDING - 2, top, panelWidth - PANEL_PADDING + 2, top + font.lineHeight + 2, HOVER_HIGHLIGHT)
            }
        } finally {
            pose.popMatrix()
        }
        if (hoveredRow != null) {
            val itemName = overlay.clickableItems[hoveredRow]
            if (itemName != null) {
                graphics.setComponentTooltipForNextFrame(
                    font,
                    listOf(Component.literal("Click to run /bz $itemName").withColor(HudText.YELLOW and 0xFFFFFF)),
                    event.mouseX,
                    event.mouseY,
                )
            }
        }
    }

    fun addTooltip(event: TooltipEvent) {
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
        val lines = rows.map { row ->
            val text = panelLine(row.text, row.color)
            row.item?.let { HudItems.component(it.name, it.id, HudText.LABEL).copy().append(text) } ?: text
        }
        val lineHeight = font.lineHeight + 2
        val width = lines.maxOf(font::width) + 2 * PANEL_PADDING
        val height = 2 * PANEL_PADDING + lines.size * lineHeight - 2
        val clickable = buildMap {
            rows.forEachIndexed { index, row -> row.item?.let { put(index, it.name) } }
        }
        return OfferOverlay(value.recommendation, lines, width, height, lineHeight, clickable)
    }

    private fun offerRows(offer: VisitorOffer, value: VisitorValue): List<OfferRow> = buildList {
        if (rareRewardWarning.value) {
            for (reward in GardenSuiteLogic.rareRewards(offer)) add(OfferRow("Rare reward: ${reward.name}", RARE_REWARD_COLOR))
        }
        for ((item, cost) in value.items) {
            val quantity = if (item.count == 1L) "" else " ×${formatDecimal(item.count, 2)}"
            add(OfferRow("$quantity: ${coins(cost)}", HudText.GRAY, item))
        }
        add(OfferRow("Total cost: ${coins(value.totalCost)}", HudText.WHITE))
        add(OfferRow("Copper: ${formatDecimal(offer.rewards.copper, 2)} (${coins(value.copperValue)})", HudText.YELLOW))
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

    private companion object {
        const val OFFER_TITLE = "Visitor offer"
        const val PANEL_PADDING = 4
        const val PANEL_GAP = 6
        const val PANEL_MARGIN = 4
        const val MIN_SIDE_WIDTH = 90
        const val PANEL_BORDER = 0xFF475761.toInt()
        const val RARE_REWARD_COLOR = 0xFFFFAA00.toInt()
        const val HOVER_HIGHLIGHT = 0x30FFFFFF
    }
}
