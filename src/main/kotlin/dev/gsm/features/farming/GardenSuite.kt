package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.farming.GardenSuiteLogic.Crop
import dev.gsm.features.farming.GardenSuiteLogic.JacobContest
import dev.gsm.features.farming.GardenSuiteLogic.Recommendation
import dev.gsm.features.farming.GardenSuiteLogic.VisitorOffer
import dev.gsm.features.farming.GardenSuiteLogic.VisitorPricing
import dev.gsm.features.farming.GardenSuiteLogic.VisitorValue
import dev.gsm.features.general.SackParser
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.chestSlots
import dev.gsm.util.drawOverlayPanel
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import java.text.NumberFormat
import java.util.Locale

internal object GardenSuite : Feature(
    "garden_suite", "garden stats", "visitor prices and farming stats",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN), defaultEnabled = true,
) {
    private val gardenHud = group("Display") {
        hud("garden_hud", "garden and jacob", HudBounds(x = 8f, y = 8f), listOf(
            "Visitors: 4/5", "Next visitor: 01:20", "Composter: 03:50 left", "Jacob: Carrot, 15:14",
            "Medal: Gold, 18,000 target", "Farming Fortune: 810", "Crops/hr: 580,000", "Coins/hr: 5.3M",
        ))
    }
    private val visitorProfitOverlay = group("Visitor Offers") { toggle("visitor_profit_overlay", "visitor prices", true) }
    private val maxCoinsPerCopper = group("Visitor Offers") {
        slider("max_coins_per_copper", "max coins per copper", GardenSuiteLogic.DEFAULT_MAX_COINS_PER_COPPER, 1_000.0..25_000.0)
    }
    private val copperValueCoins = group("Visitor Offers") {
        slider("copper_value_coins", "coins per copper", GardenSuiteLogic.DEFAULT_COPPER_VALUE, 1_000.0..15_000.0)
    }
    private val rareRewardWarning = group("Visitor Offers") { toggle("rare_reward_warning", "rare reward warning", true) }
    private val visitorFullAlert = group("Alerts") { toggle("visitor_full_alert", "full visitor queue alert", true) }
    private val jacobAlerts = group("Alerts") { toggle("jacob_alerts", "jacob contest alert", true) }
    private val composterAlerts = group("Alerts") { toggle("composter_alerts", "composter empty alert", true) }

    private data class OfferOverlay(
        val recommendation: Recommendation?,
        val lines: List<Component>,
        val width: Int,
        val height: Int,
    )
    private data class OfferRow(val text: String, val color: Int)

    private val amounts = NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 2 }
    private val farming = GardenSuiteLogic.FarmingSession()
    private val sackCrops = GardenSackCrops()
    private var pendingSackHarvest = false
    private var gardenActive = false
    private var tab: GardenSuiteLogic.GardenTab? = null
    private var lastVisitorCount: Int? = null
    private var composterWasEmpty: Boolean? = null
    private var sidebarSeen = false
    private var contest: JacobContest? = null
    private var sidebarFortune: Double? = null
    private val offers = GardenSuiteLogic.VisitorOverlayCache(::buildOfferOverlay)

    init {
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderOffer)
        listen<TooltipEvent>(GsmMod.events, handler = ::offerTooltip)
        listen<ScoreboardUpdateEvent>(GsmMod.events) { observeSidebar(it.lines) }
        listen<TabListUpdateEvent>(GsmMod.events) { observeTab(it.lines) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && SackParser.isSackMessage(event.plain)) {
                if (sackCrops.observe(SackParser.chatChanges(event.formatted))) pendingSackHarvest = true
            }
        }
        GsmMod.events.subscribe<ClientTickEvent> { tick(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, gardenHud, ::hudContent)
    }

    override fun onDisable() = clear()

    private fun tick(client: Minecraft) {
        if (!enabled || !GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island !in islands) {
            if (gardenActive) clear()
            return
        }
        if (!gardenActive) {
            gardenActive = true
            if (tab == null) observeTab(GsmMod.skyBlock.tabLines)
            if (!sidebarSeen) observeSidebar(GsmMod.skyBlock.scoreboardLines)
        }
        val player = client.player
        val screen = client.gui.screen() as? AbstractContainerScreen<*>
        updateOffer(screen)
        val now = nowMs()
        val sackReport = pendingSackHarvest
        pendingSackHarvest = false
        if (player == null || screen != null) {
            farming.observeInventory(null, now)
            return
        }
        val counts = buildMap<Crop, Long> {
            for (stack in player.inventory.nonEquipmentItems) {
                if (stack.isEmpty) continue
                val id = SkyBlockItemUtil.metadata(stack).id ?: continue
                val product = GardenSuiteLogic.cropProduct(id) ?: continue
                put(product.crop, (get(product.crop) ?: 0) + stack.count.toLong() * product.units)
            }
        }
        farming.observeInventory(sackCrops.combinedWith(counts), now, sackReport)
    }

    private fun observeTab(lines: List<String>) {
        val state = GardenSuiteLogic.tab(lines)
        tab = state
        state.visitors?.let { count ->
            val previous = lastVisitorCount
            val capacity = GardenSuiteLogic.VISITOR_CAPACITY
            if (visitorFullAlert.value && previous != null && previous < capacity && count >= capacity) {
                PopupManager.toast("Visitor Arrived", "Visitor queue is full ($count/$capacity)")
            }
            lastVisitorCount = count
        }
        state.composter?.let {
            val shortage = it.shortage
            if (composterAlerts.value && shortage != null && composterWasEmpty == false) {
                PopupManager.toast("Composter Empty", shortage, HudText.RED)
            }
            if (shortage != null || it.status != null || it.timeLeft != null || it.fuel != null || it.organicMatter != null) {
                composterWasEmpty = shortage != null
            }
        }
    }

    private fun observeSidebar(lines: List<String>) {
        val previous = contest
        val current = GardenSuiteLogic.jacobContest(lines)
        contest = current
        sidebarFortune = GardenSuiteLogic.farmingFortune(lines)
        if (jacobAlerts.value && sidebarSeen && previous == null && current != null) {
            PopupManager.banner("Jacob's Contest Started", current.crop.displayName)
        }
        sidebarSeen = true
        farming.observeContest(current, nowMs())
    }

    private fun hudContent(preview: Boolean): HudContent? {
        if (preview) return HudText.lines(gardenHud.previewLines)
        val currentTab = tab
        val lines = buildList {
            currentTab?.visitors?.let { add(HudText.labelled("Visitors: $it/${GardenSuiteLogic.VISITOR_CAPACITY}")) }
            currentTab?.nextVisitor?.let { add(HudText.labelled("Next visitor: $it")) }
            currentTab?.composter?.takeUnless { Composter.enabled }?.let { composter ->
                val shortage = composter.shortage
                val timeLeft = composter.timeLeft?.let { if (it.any(Char::isDigit)) "$it left" else it }
                val status = shortage ?: timeLeft ?: composter.status ?: "Unknown"
                addAll(HudText.value("Composter", status, if (shortage == null) HudText.YELLOW else HudText.RED).lines)
            }
            currentTab?.spray?.takeUnless { PestTracker.enabled }?.let { add(HudText.labelled("Spray: ${it.name}, ${formatDuration(it.timeLeftMillis)}")) }
            contest?.let { current ->
                val time = current.timeLeftMillis?.let { ", ${formatDuration(it)}" }.orEmpty()
                add(HudText.labelled("Jacob: ${current.crop.displayName}$time"))
                current.collected?.let { add(HudText.labelled("Collected: ${amounts.format(it)}")) }
                current.medal?.let { medal ->
                    val value = buildString {
                        append(medal.name)
                        medal.percentile?.let { append(", top ${amounts.format(it)}%") }
                        medal.target?.let { append(", ${amounts.format(it)} target") }
                        medal.delta?.let { append(", ${if (it > 0) "+" else ""}${amounts.format(it)}") }
                    }
                    add(HudText.labelled("Medal: $value"))
                }
            }
            (currentTab?.farmingFortune ?: sidebarFortune)?.takeUnless { FarmingStats.enabled }?.let {
                add(HudText.labelled("Farming Fortune: ${amounts.format(it)}"))
            }
            val bazaar = GsmMod.prices.currentSnapshot().bazaar
            farming.rates { bazaar[it]?.sellPrice }?.let {
                add(HudText.labelled("Crops/hr: ${amounts.format(it.cropsPerHour)}"))
                it.coinsPerHour?.let { coins -> add(HudText.labelled("coins/h: ${formatCoins(coins)}")) }
            }
        }
        return lines.takeIf { it.isNotEmpty() }?.let(::HudContent)
    }

    private fun updateOffer(screen: AbstractContainerScreen<*>?) {
        if (!visitorProfitOverlay.value || screen == null) {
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
        if (!visitorProfitOverlay.value) return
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
        if (!visitorProfitOverlay.value) return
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
            GardenSuiteLogic.Recommendation.ACCEPT -> {
                val reason = if (net != null && net < 0) ", copper target met" else ""
                add(OfferRow("ACCEPT$reason", HudText.GREEN))
            }
            GardenSuiteLogic.Recommendation.DECLINE -> add(OfferRow("DECLINE", HudText.RED))
            null -> add(OfferRow("Price unavailable", HudText.YELLOW))
        }
    }

    private fun coins(amount: Double?): String = amount?.let { "${formatCoins(it)} coins" } ?: "-"

    private fun clear() {
        gardenActive = false
        tab = null
        lastVisitorCount = null
        composterWasEmpty = null
        sidebarSeen = false
        contest = null
        sidebarFortune = null
        farming.reset()
        sackCrops.clear()
        pendingSackHarvest = false
        offers.clear()
    }

    private const val OFFER_TITLE = "Visitor offer"
    private const val PANEL_PADDING = 4
    private const val PANEL_GAP = 6
    private const val PANEL_MARGIN = 4
    private const val MIN_SIDE_WIDTH = 90
    private const val PANEL_BORDER = 0xFF475761.toInt()
    private const val RARE_REWARD_COLOR = 0xFFFFAA00.toInt()
}

internal class GardenSackCrops {
    private val cropChanges = mutableMapOf<Crop, Long>()

    fun observe(changes: List<SackParser.Change>): Boolean {
        var hasCropGain = false
        for ((name, delta) in changes) {
            val product = GardenSuiteLogic.cropProduct(GardenSuiteLogic.bazaarId(name)) ?: continue
            val units = product.units.toLong()
            if (delta < Long.MIN_VALUE / units || delta > Long.MAX_VALUE / units) continue
            val change = delta * units
            val previous = cropChanges[product.crop] ?: 0L
            if (change > 0 && previous > Long.MAX_VALUE - change) continue
            if (change < 0 && previous < Long.MIN_VALUE - change) continue
            cropChanges[product.crop] = previous + change
            if (change > 0) hasCropGain = true
        }
        return hasCropGain
    }

    fun combinedWith(inventory: Map<Crop, Long>): Map<Crop, Long> {
        if (cropChanges.isEmpty()) return inventory
        return inventory.toMutableMap().apply {
            for ((crop, change) in cropChanges) {
                val count = get(crop) ?: 0L
                put(crop, change.coerceAtMost(Long.MAX_VALUE - count) + count)
            }
        }
    }

    fun clear() = cropChanges.clear()
}
