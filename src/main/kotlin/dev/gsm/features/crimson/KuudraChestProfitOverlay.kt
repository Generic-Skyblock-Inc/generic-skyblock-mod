package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.data.PriceService
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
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
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack

@GsmFeature
internal object KuudraChestProfitOverlay : Feature(
    "kuudra_chest_profit", "Kuudra Chest Profit", "shows reward values and chest profit", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.KUUDRA), defaultEnabled = true,
) {
    private const val OPEN_CHEST_SLOT = 31
    private const val FIRST_CONTROL_ROW = 27
    private const val SLOT_LABEL_SCALE = 0.65f
    private const val PROFIT_COLOR = 0xFF94D3A4.toInt()
    private const val LOSS_COLOR = 0xFFF6A59A.toInt()
    private const val PANEL_ALPHA = 0xDF

    private data class RewardSlot(val slot: Slot, val reward: KuudraChestProfit.Reward)
    private data class SlotValue(val slot: Slot, val label: String, val color: Int)
    private data class ChestOverlay(val header: List<Component>, val color: Int, val slots: List<SlotValue>)

    private var chestScreen: AbstractContainerScreen<*>? = null
    private var chestItems = emptyList<ItemStack>()
    private var chestPrices: PriceService.Snapshot? = null
    private var chestEssenceMultiplier = 1.0
    private var chestOverlay: ChestOverlay? = null

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            updateChest(event.client.gui.screen() as? AbstractContainerScreen<*>)
        }
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderChest)
        GsmMod.events.subscribe<WorldChangeEvent> { clearChest() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearChest() }
    }

    override fun onDisable() = clearChest()

    private fun updateChest(screen: AbstractContainerScreen<*>?) {
        val chest = screen?.title?.string?.let(KuudraChestProfit.Chest::fromTitle)
        if (screen == null || chest == null) {
            if (chestScreen != null) clearChest()
            return
        }
        val slots = screen.chestSlots()
        val prices = GsmMod.prices.currentSnapshot()
        val essenceMultiplier = CrimsonHelpers.kuudraEssenceMultiplier
        val sameItems = slots.size == chestItems.size && slots.indices.all { ItemStack.matches(slots[it].item, chestItems[it]) }
        if (screen === chestScreen && sameItems && prices === chestPrices && chestEssenceMultiplier == essenceMultiplier) return
        if (screen !== chestScreen || !sameItems) chestItems = slots.map { it.item.copy() }
        chestScreen = screen
        chestPrices = prices
        chestEssenceMultiplier = essenceMultiplier
        chestOverlay = buildChestOverlay(chest, slots, prices, essenceMultiplier)
    }

    private fun buildChestOverlay(
        chest: KuudraChestProfit.Chest, slots: List<Slot>, prices: PriceService.Snapshot, essenceMultiplier: Double,
    ): ChestOverlay? {
        val open = slots.getOrNull(OPEN_CHEST_SLOT)?.takeIf { !it.item.isEmpty } ?: return null
        val openData = SkyBlockItemUtil.metadata(open.item)
        if (openData.displayName !in setOf("Open Reward Chest", "Free Chest", "Paid Chest")) return null
        val cost = KuudraChestProfit.openCost(chest, openData.lore) ?: return null
        val rewardSlots = slots.take(FIRST_CONTROL_ROW).mapNotNull { slot ->
            if (slot.item.isEmpty) return@mapNotNull null
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            val reward = KuudraChestProfit.Reward(metadata.displayName, metadata.marketId, slot.item.count, metadata.lore)
            if (metadata.id == null && !KuudraChestProfit.isRewardPreview(reward)) return@mapNotNull null
            RewardSlot(slot, reward)
        }
        val rewards = if (rewardSlots.isEmpty()) KuudraChestProfit.rewardsFromLore(openData.lore) else rewardSlots.map(RewardSlot::reward)
        if (rewards.isEmpty()) return null
        val profit = KuudraChestProfit.calculate(rewards, cost, prices::unitPrice, essenceMultiplier) { id ->
            prices.bazaar[id]?.buyPrice?.takeIf { it.isFinite() && it > 0 } ?: prices.unitPrice(id)
        }
        val sign = if (profit.net > 0) "+" else ""
        val estimate = if (profit.estimated) " est" else ""
        val label = "profit: $sign${formatCoins(profit.net)}$estimate, cost: ${formatCoins(profit.cost)}"
        val values = rewardSlots.zip(profit.rewardValues) { reward, value ->
            SlotValue(reward.slot, value?.let(::formatCoins) ?: "?", if (value == null) LOSS_COLOR else PROFIT_COLOR)
        }
        val costLabel = if (profit.cost == 0.0) "Free" else "-${formatCoins(profit.cost)}"
        val color = if (profit.net >= 0) PROFIT_COLOR else LOSS_COLOR
        val header = listOf(Component.literal(label).withColor(ColorUtil.rgb(color)))
        return ChestOverlay(header, color, values + SlotValue(open, costLabel, LOSS_COLOR))
    }

    private fun renderChest(event: ContainerRenderEvent) {
        if (event.screen !== chestScreen) return
        val overlay = chestOverlay ?: return
        val graphics = event.graphics
        drawChestHeader(graphics, event.screen, overlay.header, overlay.color, bgAlpha = PANEL_ALPHA)

        for (value in overlay.slots) {
            val slotX = slotScreenX(event.screen, value.slot)
            val slotY = slotScreenY(event.screen, value.slot)
            drawFittedSlotBadge(graphics, slotX, slotY, value.label, value.color, SLOT_LABEL_SCALE, topLeft = false)
        }
    }

    private fun clearChest() {
        chestScreen = null
        chestItems = emptyList()
        chestPrices = null
        chestOverlay = null
    }
}
