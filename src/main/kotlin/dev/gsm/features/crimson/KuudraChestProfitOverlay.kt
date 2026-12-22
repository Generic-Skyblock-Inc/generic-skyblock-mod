package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.data.PriceService
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.TooltipEvent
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
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack

@GsmFeature
internal object KuudraChestProfitOverlay : Feature(
    "kuudra_profit", "Kuudra Chest Profit", "reward chest values, vesuvius chest profit and key costs", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.KUUDRA, SkyBlockIsland.CRIMSON_ISLE), defaultEnabled = true,
) {
    private const val OPEN_CHEST_SLOT = 31
    private const val FIRST_CONTROL_ROW = 27
    private const val SLOT_LABEL_SCALE = 0.65f
    private const val PROFIT_COLOR = 0xFF94D3A4.toInt()
    private const val LOSS_COLOR = 0xFFF6A59A.toInt()
    private const val UNOPENED_COLOR = 0xFF55FF55.toInt()
    private const val OPENED_COLOR = 0xFFFF5555.toInt()
    private const val BEST_COLOR = 0xFFFF55FF.toInt()
    private const val KEY_COLOR = 0xFFAAAAAA.toInt()
    private const val PANEL_ALPHA = 0xDF
    private const val VESUVIUS_UPDATE_INTERVAL = 5
    private const val REROLL_SHARD = "Reroll Shard"
    private val kuudraOnly = setOf(SkyBlockIsland.KUUDRA)
    private val crimsonIsleOnly = setOf(SkyBlockIsland.CRIMSON_ISLE)

    private val rewardChestProfit =
        toggle("reward_chest_profit", "Reward Chest Profit", true).describedAs("reward values and profit in the chest after a run")
    private val vesuviusSolver =
        toggle("vesuvius_solver", "Vesuvius Chest Profit", true).describedAs("marks unopened runs and the best kuudra chest")
    private val keyPriceTooltip = toggle("key_price_tooltip", "Kuudra Key Cost Tooltip", true)
    private val kuudraPetBonus = slider("kuudra_pet_bonus", "Kuudra Pet Essence Bonus %", 0.0, 0.0..20.0)
    private val lavaLeechBonus = slider("lava_leech_bonus", "Lava Leech Essence Bonus %", 0.0, 0.0..13.0)
    internal val essenceMultiplier: Double
        get() = KuudraChestProfit.essenceMultiplier(kuudraPetBonus.value, lavaLeechBonus.value)

    internal data class RewardSlot(val slot: Slot, val reward: KuudraChestProfit.Reward)
    internal data class RewardChest(
        val open: Slot, val cost: KuudraChestProfit.Cost, val slots: List<RewardSlot>, val rewards: List<KuudraChestProfit.Reward>,
    )
    private data class SlotValue(val slot: Slot, val label: String, val color: Int)
    private data class ChestOverlay(val header: List<Component>, val color: Int, val slots: List<SlotValue>)
    private data class VesuviusSlot(val slot: Slot, val color: Int, val label: String?)
    private data class VesuviusOverlay(val screen: AbstractContainerScreen<*>, val slots: List<VesuviusSlot>, val header: Component?)

    private var chestScreen: AbstractContainerScreen<*>? = null
    private var chestItems = emptyList<ItemStack>()
    private var chestPrices: PriceService.Snapshot? = null
    private var chestEssenceMultiplier = 1.0
    private var chestOverlay: ChestOverlay? = null
    private var vesuvius: VesuviusOverlay? = null
    private var vesuviusUpdateDelay = 0

    init {
        GsmMod.events.subscribe<ClientTickEvent>(islandScope = kuudraOnly, enabledCheck = { enabled }) { event ->
            updateChest(event.client.gui.screen() as? AbstractContainerScreen<*>)
        }
        GsmMod.events.subscribe<ClientTickEvent>(islandScope = crimsonIsleOnly, enabledCheck = { enabled }, handler = ::onCrimsonIsleTick)
        GsmMod.events.subscribe<TooltipEvent>(islandScope = crimsonIsleOnly, enabledCheck = { enabled }, handler = ::keyTooltip)
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::renderChest)
        listen<ContainerRenderEvent.BeforeSlots>(GsmMod.events, handler = ::highlightVesuvius)
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::badgeVesuvius)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        clearChest()
        vesuvius = null
        vesuviusUpdateDelay = 0
    }

    private fun updateChest(screen: AbstractContainerScreen<*>?) {
        val chest = screen?.title?.string?.let(KuudraChestProfit.Chest::fromTitle)
        if (screen == null || chest == null || !rewardChestProfit.value) {
            if (chestScreen != null) clearChest()
            return
        }
        val slots = screen.chestSlots()
        val prices = GsmMod.prices.currentSnapshot()
        val multiplier = essenceMultiplier
        val sameItems = slots.size == chestItems.size && slots.indices.all { ItemStack.matches(slots[it].item, chestItems[it]) }
        if (screen === chestScreen && sameItems && prices === chestPrices && chestEssenceMultiplier == multiplier) return
        if (screen !== chestScreen || !sameItems) chestItems = slots.map { it.item.copy() }
        chestScreen = screen
        chestPrices = prices
        chestEssenceMultiplier = multiplier
        chestOverlay = buildChestOverlay(chest, slots, prices, multiplier)
    }

    internal fun readRewardChest(chest: KuudraChestProfit.Chest, slots: List<Slot>): RewardChest? {
        val open = slots.getOrNull(OPEN_CHEST_SLOT)?.takeIf { !it.item.isEmpty } ?: return null
        val openData = SkyBlockItemUtil.metadata(open.item)
        if (openData.displayName !in setOf("Open Reward Chest", "Free Chest", "Paid Chest")) return null
        val cost = KuudraChestProfit.openCost(chest, openData.lore) ?: return null
        val rewardSlots = slots.take(FIRST_CONTROL_ROW).mapNotNull { slot ->
            if (slot.item.isEmpty) return@mapNotNull null
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            if (metadata.displayName == REROLL_SHARD) return@mapNotNull null
            val reward = KuudraChestProfit.Reward(metadata.displayName, metadata.marketId, slot.item.count, metadata.lore)
            if (metadata.id == null && !KuudraChestProfit.isRewardPreview(reward)) return@mapNotNull null
            RewardSlot(slot, reward)
        }
        val rewards = if (rewardSlots.isEmpty()) KuudraChestProfit.rewardsFromLore(openData.lore) else rewardSlots.map(RewardSlot::reward)
        return if (rewards.isEmpty()) null else RewardChest(open, cost, rewardSlots, rewards)
    }

    private fun chestProfit(
        rewards: List<KuudraChestProfit.Reward>, cost: KuudraChestProfit.Cost, prices: PriceService.Snapshot,
        multiplier: Double = essenceMultiplier,
    ): KuudraChestProfit.Profit = KuudraChestProfit.calculate(rewards, cost, prices::unitPrice, multiplier) { buyPrice(prices, it) }

    internal fun buyPrice(prices: PriceService.Snapshot, id: String): Double? =
        prices.bazaar[id]?.buyPrice?.takeIf { it.isFinite() && it > 0 } ?: prices.unitPrice(id)

    private fun buildChestOverlay(
        chest: KuudraChestProfit.Chest, slots: List<Slot>, prices: PriceService.Snapshot, essenceMultiplier: Double,
    ): ChestOverlay? {
        val read = readRewardChest(chest, slots) ?: return null
        val profit = chestProfit(read.rewards, read.cost, prices, essenceMultiplier)
        val sign = if (profit.net > 0) "+" else ""
        val estimate = if (profit.estimated) " est" else ""
        val label = "Profit: $sign${formatCoins(profit.net)}$estimate, cost: ${formatCoins(profit.cost)}"
        val values = read.slots.zip(profit.rewardValues) { reward, value ->
            SlotValue(reward.slot, value?.let(::formatCoins) ?: "?", if (value == null) LOSS_COLOR else PROFIT_COLOR)
        }
        val costLabel = if (profit.cost == 0.0) "Free" else "-${formatCoins(profit.cost)}"
        val color = if (profit.net >= 0) PROFIT_COLOR else LOSS_COLOR
        val header = listOf(Component.literal(label).withColor(ColorUtil.rgb(color)))
        return ChestOverlay(header, color, values + SlotValue(read.open, costLabel, LOSS_COLOR))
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

    private fun onCrimsonIsleTick(event: ClientTickEvent) {
        if (event.client.level == null || event.client.player == null) return
        if (vesuviusUpdateDelay-- > 0) return
        vesuviusUpdateDelay = VESUVIUS_UPDATE_INTERVAL - 1
        val container = event.client.gui.screen() as? AbstractContainerScreen<*>
        val title = container?.title?.string
        vesuvius = when {
            !vesuviusSolver.value || container == null || title == null -> null
            VesuviusMenu.isLootMenu(title) -> VesuviusOverlay(container, lootSlots(container), null)
            VesuviusMenu.isRunMenu(title) -> runOverlay(container)
            else -> null
        }
    }

    private fun lootSlots(screen: AbstractContainerScreen<*>): List<VesuviusSlot> = screen.chestSlots().mapNotNull { slot ->
        if (slot.item.isEmpty) return@mapNotNull null
        val metadata = SkyBlockItemUtil.metadata(slot.item)
        val color = when (VesuviusMenu.lootState(metadata.displayName, metadata.lore)) {
            VesuviusMenu.LootState.UNOPENED -> UNOPENED_COLOR
            VesuviusMenu.LootState.OPENED -> OPENED_COLOR
            null -> return@mapNotNull null
        }
        VesuviusSlot(slot, color, VesuviusMenu.tierLabel(metadata.lore))
    }

    private fun runOverlay(screen: AbstractContainerScreen<*>): VesuviusOverlay? {
        val prices = GsmMod.prices.currentSnapshot()
        val chests = screen.chestSlots().mapNotNull { slot ->
            if (slot.item.isEmpty) return@mapNotNull null
            val metadata = SkyBlockItemUtil.metadata(slot.item)
            val chest = VesuviusMenu.chest(metadata.displayName) ?: return@mapNotNull null
            val cost = KuudraChestProfit.openCost(chest, metadata.lore) ?: return@mapNotNull null
            val rewards = KuudraChestProfit.rewardsFromLore(metadata.lore).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            slot to chestProfit(rewards, cost, prices)
        }
        if (chests.isEmpty()) return null
        val best = chests.maxBy { it.second.net }
        val slots = chests.map { (slot, profit) ->
            val color = when {
                slot === best.first && profit.net > 0 -> BEST_COLOR
                profit.net >= 0 -> UNOPENED_COLOR
                else -> OPENED_COLOR
            }
            VesuviusSlot(slot, color, estimatedProfit(profit))
        }
        val header = Component.literal("Best: ${estimatedProfit(best.second)}, cost ${formatCoins(best.second.cost)}")
            .withColor(ColorUtil.rgb(if (best.second.net >= 0) BEST_COLOR else OPENED_COLOR))
        return VesuviusOverlay(screen, slots, header)
    }

    private fun signedCoins(amount: Double): String = (if (amount > 0) "+" else "") + formatCoins(amount)

    private fun estimatedProfit(profit: KuudraChestProfit.Profit): String =
        signedCoins(profit.net) + if (profit.estimated) " est" else ""

    private fun highlightVesuvius(event: ContainerRenderEvent.BeforeSlots) {
        val overlay = vesuvius?.takeIf { it.screen === event.screen } ?: return
        for (entry in overlay.slots) event.highlightSlot(entry.slot, entry.color, fillAlpha = 0x50, borderAlpha = 0xB0)
    }

    private fun badgeVesuvius(event: ContainerRenderEvent) {
        val overlay = vesuvius?.takeIf { it.screen === event.screen } ?: return
        overlay.header?.let { drawChestHeader(event.graphics, event.screen, listOf(it), BEST_COLOR, bgAlpha = PANEL_ALPHA) }
        for (entry in overlay.slots) {
            val label = entry.label ?: continue
            drawFittedSlotBadge(event.graphics, slotScreenX(event.screen, entry.slot), slotScreenY(event.screen, entry.slot), label,
                entry.color, SLOT_LABEL_SCALE, topLeft = false)
        }
    }

    private fun keyTooltip(event: TooltipEvent) {
        if (!keyPriceTooltip.value) return
        val key = KuudraChestProfit.keyById(SkyBlockItemUtil.metadata(event.stack).id) ?: return
        val prices = GsmMod.prices.currentSnapshot()
        val price = KuudraChestProfit.keyPrice(key, prices::unitPrice) { buyPrice(prices, it) }
        val label = if (price.crafted) "Craft cost" else "Key cost"
        event.lines.add(Component.literal("$label: ${formatCoins(price.coins)}").withColor(ColorUtil.rgb(KEY_COLOR)))
    }
}
