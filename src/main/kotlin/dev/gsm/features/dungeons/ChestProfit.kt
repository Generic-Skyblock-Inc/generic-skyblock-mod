package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.data.PriceService
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.drawChestHeader
import dev.gsm.util.formatCoins
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component

internal object ChestProfit : Feature(
    "chest_profit", "Chest Profit", "profit of each dungeon chest", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS, SkyBlockIsland.DUNGEON_HUB),
) {
    private val chestTypes = setOf("Wood", "Gold", "Diamond", "Emerald", "Obsidian", "Bedrock")

    private var currentScreen: AbstractContainerScreen<*>? = null
    private var board = DungeonBoardRevision()
    private var rewardCost: ChestProfitCalculator.Cost? = null
    private var rewards = emptyList<ChestProfitCalculator.Reward>()
    private var previousPrices: PriceService.Snapshot? = null
    private var header: List<Component>? = null

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val screen = event.client.gui.screen() as? AbstractContainerScreen<*>
            if (screen == null) {
                if (currentScreen != null) clear()
            } else update(screen)
        }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            if (event.screen !== currentScreen) return@listen
            val value = header ?: return@listen
            drawChestHeader(event.graphics, event.screen, value, HEADER_BORDER, HEADER_ALPHA, rightAligned = true)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun update(screen: AbstractContainerScreen<*>) {
        val type = screen.title.string.removeSuffix(" Chest")
        if (type !in chestTypes) {
            if (currentScreen != null) clear()
            return
        }
        val slots = screen.chestSlots()
        val open = slots.getOrNull(31)?.item
        if (open == null || open.isEmpty || open.hoverName.string != "Open Reward Chest") {
            if (currentScreen != null) clear()
            return
        }

        val prices = GsmMod.prices.currentSnapshot()
        if (screen !== currentScreen) {
            currentScreen = screen
            board = DungeonBoardRevision()
        }
        if (board.update(slots)) {
            rewardCost = ChestProfitCalculator.openCost(SkyBlockItemUtil.metadata(open).lore, type == "Wood")
            rewards = slots.asSequence().take(27).filter { !it.item.isEmpty }.mapNotNull { slot ->
                val item = slot.item
                val data = SkyBlockItemUtil.metadata(item)
                if (data.id == null && " Essence" !in data.displayName && data.lore.none { " Essence" in it }) return@mapNotNull null
                ChestProfitCalculator.Reward(data.displayName, data.marketId, item.count, data.lore)
            }.toList()
        } else if (prices === previousPrices) return
        previousPrices = prices

        val cost = rewardCost
        header = if (cost == null || rewards.isEmpty()) null else {
            val profit = ChestProfitCalculator.calculate(rewards, cost, prices::unitPrice)
            val estimate = if (profit.estimated) " est." else ""
            val sign = if (profit.net > 0) "+" else ""
            val text = "Profit: $sign${formatCoins(profit.net)}$estimate (${formatCoins(profit.gross)} - ${formatCoins(profit.cost)})"
            val tint = if (profit.net >= 0) 0x94D3A4 else 0xF6A59A
            val line = Component.literal(text).withColor(tint)
            listOf(line)
        }
    }

    private fun clear() {
        currentScreen = null
        board = DungeonBoardRevision()
        rewardCost = null
        rewards = emptyList()
        previousPrices = null
        header = null
    }

    private const val HEADER_BORDER = 0xDF171C20.toInt()
    private const val HEADER_ALPHA = 0xDF
}
