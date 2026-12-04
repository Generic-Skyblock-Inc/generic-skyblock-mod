package dev.gsm.features.dungeons

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.data.AvgBinWindow
import dev.gsm.core.data.PriceService
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.ColorUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.drawChestHeader
import dev.gsm.util.drawFittedSlotBadge
import dev.gsm.util.formatCoins
import dev.gsm.util.highlightSlot
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.Slot

@GsmFeature
internal object ChestProfit : Feature(
    "chest_profit", "Dungeon Chest Profit", "dungeon chest profit, croesus and kismet", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS, SkyBlockIsland.DUNGEON_HUB),
) {
    private val chestTypes = setOf("Wood", "Gold", "Diamond", "Emerald", "Obsidian", "Bedrock")

    private val croesusRunStates = group("Croesus") { toggle("croesus_run_states", "Mark Opened Runs", true) }
    private val croesusProfit = group("Croesus") { toggle("croesus_profit", "Croesus Chest Profit", true) }
    private val croesusSummary = group("Croesus") { toggle("croesus_summary", "Unclaimed Value Summary", true) }
    private val rewardChestProfit = group("Reward Chests") { toggle("reward_chest_profit", "Reward Chest Profit", true) }
    private val countEssence = toggle("count_essence", "Count Essence Value", true)
    private val binPricing = dropdown(
        "bin_pricing", "BIN Price", ChestProfitCalculator.BinPricing.entries.map { it.label }, ChestProfitCalculator.BinPricing.LOWEST.label,
    ).describedAs("price for items not on bazaar")
    private val rerollHelper = group("Kismet") { toggle("reroll_helper", "Reroll Helper", true) }
    private val expectedRerollProfit = group("Kismet") {
        slider("expected_reroll_profit", "Expected Reroll Profit", 5.0, 0.0..500.0)
            .describedAs("average profit of a fresh roll in millions")
    }

    private data class RerollAdvice(val slot: Slot, val kismetPrice: Double?, val worthIt: Boolean)
    private class AveragedPrices(
        val source: PriceService.Snapshot, val window: AvgBinWindow, val historyVersion: Long, val prices: PriceService.Snapshot,
    )

    private var currentScreen: AbstractContainerScreen<*>? = null
    private var board = DungeonBoardRevision()
    private var rewardCost: ChestProfitCalculator.Cost? = null
    private var rewards = emptyList<ChestProfitCalculator.Reward>()
    private var rerollSlot: Pair<Slot, ChestProfitCalculator.Reroll>? = null
    private var previousPrices: PriceService.Snapshot? = null
    private var previousExpectedReroll: Double? = null
    private var previousCountEssence: Boolean? = null
    private var previousRewardProfit: Boolean? = null
    private var header: List<Component>? = null
    private var reroll: RerollAdvice? = null
    private var averagedPrices: AveragedPrices? = null

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val screen = event.client.gui.screen() as? AbstractContainerScreen<*>
            if (screen != null && (croesusRunStates.value || croesusProfit.value || croesusSummary.value) &&
                CroesusOverlay.handles(screen.title.string)
            ) {
                CroesusOverlay.update(screen, pricingSnapshot(), croesusOptions())
            } else CroesusOverlay.close()
            if (screen == null) {
                if (currentScreen != null) clear()
            } else update(screen)
        }
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events) { event ->
            CroesusOverlay.renderBeforeSlots(event)
            val advice = reroll ?: return@listen
            if (event.screen === currentScreen && advice.worthIt) {
                event.highlightSlot(advice.slot, CroesusOverlay.PROFIT_COLOR, fillAlpha = 0x58)
            }
        }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            CroesusOverlay.render(event)
            if (event.screen !== currentScreen) return@listen
            val value = header ?: return@listen
            drawChestHeader(event.graphics, event.screen, value, HEADER_BORDER, HEADER_ALPHA, rightAligned = true)
            val advice = reroll ?: return@listen
            val label = advice.kismetPrice?.let(::formatCoins) ?: "?"
            val x = slotScreenX(event.screen, advice.slot)
            val y = slotScreenY(event.screen, advice.slot)
            drawFittedSlotBadge(event.graphics, x, y, label, CroesusOverlay.LOSS_COLOR, BADGE_SCALE, topLeft = false)
        }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*>) {
                ScreenMouseEvents.beforeMouseClick(screen).register { _, click ->
                    if (enabled && (click.button() == InputConstants.MOUSE_BUTTON_LEFT ||
                            click.button() == InputConstants.MOUSE_BUTTON_RIGHT)
                    ) CroesusOverlay.recordClick(screen)
                }
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            clear()
            CroesusOverlay.reset()
        }
    }

    override fun onDisable() {
        clear()
        CroesusOverlay.reset()
    }

    private fun pricingSnapshot(): PriceService.Snapshot {
        val source = GsmMod.prices.currentSnapshot()
        val window = ChestProfitCalculator.BinPricing.fromLabel(binPricing.value).window ?: return source
        val historyVersion = GsmMod.prices.binHistoryVersion
        averagedPrices?.takeIf { it.source === source && it.window == window && it.historyVersion == historyVersion }?.let { return it.prices }
        val prices = ChestProfitCalculator.withAverageBin(source, GsmMod.prices.averageLowestBins(window))
        averagedPrices = AveragedPrices(source, window, historyVersion, prices)
        return prices
    }

    private fun croesusOptions() =
        CroesusOverlay.Options(croesusRunStates.value, croesusProfit.value, croesusSummary.value, countEssence.value)

    private fun update(screen: AbstractContainerScreen<*>) {
        val type = screen.title.string.removeSuffix(" Chest")
        if (type !in chestTypes) {
            if (currentScreen != null) clear()
            return
        }
        val slots = screen.chestSlots()
        val open = slots.getOrNull(OPEN_CHEST_SLOT)?.item
        if (open == null || open.isEmpty || open.hoverName.string != "Open Reward Chest") {
            if (currentScreen != null) clear()
            return
        }

        val prices = pricingSnapshot()
        val expectedReroll = if (rerollHelper.value) expectedRerollProfit.value * 1_000_000 else null
        if (screen !== currentScreen) {
            currentScreen = screen
            board = DungeonBoardRevision()
        }
        if (board.update(slots)) {
            rewardCost = ChestProfitCalculator.openCost(SkyBlockItemUtil.metadata(open).lore, type == "Wood")
            rewards = slots.asSequence().take(REWARD_SLOTS).filter { !it.item.isEmpty }.mapNotNull { slot ->
                val item = slot.item
                val data = SkyBlockItemUtil.metadata(item)
                if (data.id == null && " Essence" !in data.displayName && data.lore.none { " Essence" in it }) return@mapNotNull null
                ChestProfitCalculator.Reward(data.displayName, data.marketId, item.count, data.lore)
            }.toList()
            rerollSlot = slots.getOrNull(REROLL_SLOT)?.takeIf { !it.item.isEmpty }?.let { slot ->
                val data = SkyBlockItemUtil.metadata(slot.item)
                ChestProfitCalculator.rerollState(data.displayName, data.lore)?.let { slot to it }
            }
        } else if (prices === previousPrices && expectedReroll == previousExpectedReroll && countEssence.value == previousCountEssence &&
            rewardChestProfit.value == previousRewardProfit
        ) return
        previousPrices = prices
        previousExpectedReroll = expectedReroll
        previousCountEssence = countEssence.value
        previousRewardProfit = rewardChestProfit.value

        val cost = rewardCost
        if (cost == null || rewards.isEmpty()) {
            header = null
            reroll = null
            return
        }
        val price = ChestProfitCalculator.pricing(countEssence.value, prices::unitPrice)
        val profit = ChestProfitCalculator.calculate(rewards, cost) { id ->
            if (id == ChestProfitCalculator.CHEST_KEY_ID) CroesusOverlay.costPrice(prices, id) else price(id)
        }
        val estimate = if (profit.estimated) " est." else ""
        val sign = if (profit.net > 0) "+" else ""
        val text = "profit $sign${formatCoins(profit.net)}$estimate (${formatCoins(profit.gross)} - ${formatCoins(profit.cost)})"
        val tint = if (profit.net >= 0) CroesusOverlay.PROFIT_COLOR else CroesusOverlay.LOSS_COLOR
        reroll = rerollAdvice(profit.net, prices, expectedReroll)
        val profitLine = Component.literal(text).withColor(ColorUtil.rgb(tint)).takeIf { rewardChestProfit.value }
        header = listOfNotNull(profitLine, rerollLine()).ifEmpty { null }
    }

    private fun rerollAdvice(net: Double, prices: PriceService.Snapshot, expectedReroll: Double?): RerollAdvice? {
        val (slot, state) = rerollSlot ?: return null
        if (expectedReroll == null || state != ChestProfitCalculator.Reroll.AVAILABLE) return null
        val kismet = CroesusOverlay.costPrice(prices, ChestProfitCalculator.KISMET_ID)
        val worthIt = kismet != null && ChestProfitCalculator.rerollWorthIt(net, kismet, expectedReroll)
        return RerollAdvice(slot, kismet, worthIt)
    }

    private fun rerollLine(): Component? {
        if (!rerollHelper.value) return null
        if (rerollSlot?.second == ChestProfitCalculator.Reroll.USED) return Component.literal("rerolled").withColor(ColorUtil.rgb(CroesusOverlay.INFO_COLOR))
        val advice = reroll ?: return null
        val price = advice.kismetPrice ?: return Component.literal("reroll, no kismet price").withColor(ColorUtil.rgb(CroesusOverlay.INFO_COLOR))
        val verdict = if (advice.worthIt) "worth it" else "keep"
        val tint = if (advice.worthIt) CroesusOverlay.PROFIT_COLOR else CroesusOverlay.INFO_COLOR
        return Component.literal("reroll ${formatCoins(price)}, $verdict").withColor(ColorUtil.rgb(tint))
    }

    private fun clear() {
        currentScreen = null
        board = DungeonBoardRevision()
        rewardCost = null
        rewards = emptyList()
        rerollSlot = null
        previousPrices = null
        previousExpectedReroll = null
        previousCountEssence = null
        previousRewardProfit = null
        header = null
        reroll = null
    }

    private const val OPEN_CHEST_SLOT = 31
    private const val REROLL_SLOT = 50
    private const val REWARD_SLOTS = 27
    private const val BADGE_SCALE = 0.6f
    private const val HEADER_BORDER = 0xDF171C20.toInt()
    private const val HEADER_ALPHA = 0xDF
}
