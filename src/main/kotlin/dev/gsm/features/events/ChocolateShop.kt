package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.data.PriceService
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.drawSidePanel
import dev.gsm.features.farming.GardenMenusLogic
import dev.gsm.ui.hud.HudText
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component

@GsmFeature
internal object ChocolateShopPrice : Feature(
    "chocolate_shop_price", "Chocolate Shop Price", "coins per million chocolate in the chocolate shop", Category.EVENTS,
    defaultEnabled = true,
) {
    private val rowsShown = slider("rows_shown", "rows shown", 10.0, 1.0..30.0)

    private data class PanelCache(
        val screen: AbstractContainerScreen<*>, val stateId: Int, val priceVersion: Long, val rows: Int, val lines: List<Component>,
    )

    private var cache: PanelCache? = null

    init {
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::render)
    }

    override fun onDisable() {
        cache = null
    }

    private fun render(event: ContainerRenderEvent) {
        if (!GsmMod.skyBlock.inSkyBlock || stripFormatting(event.screen.title.string).trim() != ChocolateShopLogic.TITLE) {
            cache = null
            return
        }
        val prices = GsmMod.prices.currentSnapshot()
        val stateId = event.screen.menu.stateId
        val rows = rowsShown.value.toInt()
        val cached = cache?.takeIf {
            it.screen === event.screen && it.stateId == stateId && it.priceVersion == prices.snapshotVersion && it.rows == rows
        }
        val lines = cached?.lines ?: panelLines(event, prices, rows).also {
            cache = PanelCache(event.screen, stateId, prices.snapshotVersion, rows, it)
        }
        event.drawSidePanel(lines)
    }

    private fun panelLines(event: ContainerRenderEvent, prices: PriceService.Snapshot, rows: Int): List<Component> {
        val offers = event.screen.chestSlots().mapNotNull { slot ->
            if (slot.item.isEmpty) return@mapNotNull null
            val item = SkyBlockItemUtil.metadata(slot.item)
            val id = item.marketId ?: item.id ?: return@mapNotNull null
            val value = prices.unitPrice(id)?.times(slot.item.count) ?: return@mapNotNull null
            ChocolateShopLogic.offer(stripFormatting(item.displayName).trim(), item.lore, value) { name ->
                prices.unitPrice(SkyBlockNumbers.normalizeItemId(name))
            }
        }
        val best = offers.sortedByDescending { it.coinsPerMillion }.take(rows)
        if (best.isEmpty()) return emptyList()
        return listOf(Component.literal("coins per 1m chocolate").withColor(HudText.AQUA and 0xFFFFFF)) + best.map { offer ->
            val color = if (offer.coinsPerMillion > 0) HudText.WHITE else HudText.RED
            Component.literal("${offer.name}: ${formatCoins(offer.coinsPerMillion)}").withColor(color and 0xFFFFFF)
        }
    }
}

internal object ChocolateShopLogic {
    const val TITLE = "Chocolate Shop"
    private const val CHOCOLATE = "Chocolate"
    private const val PER_MILLION = 1_000_000.0

    data class Offer(val name: String, val chocolate: Long, val coinsPerMillion: Double)

    fun offer(name: String, lore: List<String>, itemValue: Double, priceOf: (String) -> Double?): Offer? {
        val costs = GardenMenusLogic.costs(lore)
        val chocolate = costs.firstOrNull { it.name.equals(CHOCOLATE, ignoreCase = true) }?.count ?: return null
        val other = costs.filterNot { it.name.equals(CHOCOLATE, ignoreCase = true) }
            .sumOf { cost -> (priceOf(cost.name) ?: 0.0) * cost.count }
        val perChocolate = GardenMenusLogic.perUnit(itemValue, other, chocolate) ?: return null
        return Offer(name, chocolate, perChocolate * PER_MILLION)
    }
}
