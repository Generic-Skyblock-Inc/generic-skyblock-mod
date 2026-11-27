package dev.gsm.features.economy

import dev.gsm.GsmMod
import dev.gsm.core.data.PriceService.BazaarPrice
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.util.formatCoins
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component

internal object ItemValueTooltip : Feature(
    "item_value_tooltip", "Item Value", "shows market prices on items", Category.ECONOMY,
) {
    private val bazaar = toggle("bazaar", "Bazaar", true)
    private val lowestBin = toggle("lowest_bin", "Lowest BIN", true)
    private val stackTotal = toggle("stack_total", "Stack total", true)

    init {
        listen<TooltipEvent>(GsmMod.events) { event ->
            val item = SkyBlockItemUtil.metadata(event.stack)
            val id = item.marketId ?: return@listen
            val prices = GsmMod.prices
            val quote = if (bazaar.value) prices.bazaarPrice(id) else null
            val bin = if (lowestBin.value && quote == null) prices.lowestBinPrice(id) else null
            val count = if (stackTotal.value) event.stack.count else 1
            val lines = valueLines(quote, bin, count, item.isUpgraded)
            lines.forEach { event.lines.add(Component.literal(it).withStyle(ChatFormatting.GRAY)) }
        }
    }
}

internal fun valueLines(bazaar: BazaarPrice?, lowestBin: Double?, count: Int, basePrice: Boolean = false): List<String> =
    when {
        bazaar != null -> buildList {
            add("${if (basePrice) "Base Bazaar" else "Bazaar"}: ${formatCoins(bazaar.sellPrice)} (sell) / ${formatCoins(bazaar.buyPrice)} (buy)")
            if (count > 1) {
                val sellTotal = formatCoins(bazaar.sellPrice * count)
                val buyTotal = formatCoins(bazaar.buyPrice * count)
                add("${if (basePrice) "Base stack" else "Stack"}: $sellTotal (sell) / $buyTotal (buy)")
            }
        }
        lowestBin != null -> buildList {
            add("${if (basePrice) "Base Lowest BIN" else "Lowest BIN"}: ${formatCoins(lowestBin)}")
            if (count > 1) add("${if (basePrice) "Base stack" else "Stack"}: ${formatCoins(lowestBin * count)}")
        }
        else -> emptyList()
    }
