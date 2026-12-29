package dev.gsm.features.economy

import dev.gsm.core.data.PriceService.BazaarPrice
import dev.gsm.ui.hud.HudItems
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDecimal
import dev.gsm.util.formatInteger
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.round
import kotlin.math.roundToInt

internal object BazaarOrderTrackerLogic {
    enum class OrderType(val label: String, val color: Int) {
        BUY("Buy", HudText.GREEN),
        SELL("Sell", HudText.COINS),
    }

    @Serializable
    data class Order(
        val type: OrderType,
        val product: String,
        val amount: Int,
        val pricePerUnit: Double,
        val filled: Int = 0,
        val full: Boolean = false,
        val claimable: Boolean = false,
        @Transient val minimumPrice: Double = pricePerUnit,
    ) {
        val key: OrderKey get() = OrderKey(type, product, pricePerUnit)
    }

    data class OrderKey(val type: OrderType, val product: String, val pricePerUnit: Double)

    sealed interface ChatUpdate {
        data class Setup(val type: OrderType, val product: String, val amount: Int, val totalCoins: Double) : ChatUpdate
        data class Filled(val type: OrderType, val product: String, val amount: Int) : ChatUpdate
        data class Claimed(
            val type: OrderType,
            val product: String,
            val amount: Int,
            val pricePerUnit: Double,
            val sellMultiplier: Double? = null,
        ) : ChatUpdate
        data class SellCancelled(val product: String, val amount: Int) : ChatUpdate
        data class BuyCancelled(val refundCoins: Double) : ChatUpdate
    }

    private const val NUMBER = "[0-9][0-9,]*(?:\\.[0-9]+)?"
    private const val COMPACT_NUMBER = "$NUMBER[kKmMbB]?"
    private val ordersTitle = Regex("(?:Your|Co-op) Bazaar Orders")
    private val itemName = Regex("(BUY|SELL) (.+)")
    private val amountLine = Regex("(?:Order|Offer) amount: ($NUMBER)x")
    private val priceLine = Regex("Price per unit: ($NUMBER) coins")
    private val filledLine = Regex("Filled: ([0-9.,]+[kKmM]?)/[0-9.,]+[kKmM]? (\\S+)")
    private val claimLine = Regex("You have $NUMBER (?:items?|coins) to claim!")
    private val ownerLine = Regex("By: (?:\\[[^]]+] )?(\\S+)")
    private val setup = Regex("\\[Bazaar] (Buy Order|Sell Offer) Setup! ($NUMBER)x (.+) for ($NUMBER) coins\\.")
    private val filled = Regex("\\[Bazaar] Your (Buy Order|Sell Offer) for ($NUMBER)x (.+) was filled!")
    private val claimedBuy = Regex("\\[Bazaar] Claimed ($NUMBER)x (.+) worth ($COMPACT_NUMBER) coins bought for ($COMPACT_NUMBER) each!")
    private val claimedSell = Regex("\\[Bazaar] Claimed ($COMPACT_NUMBER) coins from selling ($NUMBER)x (.+) at ($COMPACT_NUMBER) each!")
    private val sellCancelled = Regex("\\[Bazaar] Cancelled! Refunded ($NUMBER)x (.+) from cancelling Sell Offer!")
    private val buyCancelled = Regex("\\[Bazaar] Cancelled! Refunded ($COMPACT_NUMBER) coins from cancelling Buy Order!")

    fun isOrdersMenu(title: String): Boolean = ordersTitle.matches(cleanText(title))

    fun parseOrder(name: String, lore: List<String>, playerName: String?): Order? {
        val (typeText, product) = itemName.matchEntire(cleanText(name))?.destructured ?: return null
        val lines = lore.map(::cleanText)
        val owner = lines.firstNotNullOfOrNull { ownerLine.matchEntire(it)?.groupValues?.get(1) }
        if (owner != null && playerName != null && !owner.equals(playerName, ignoreCase = true)) return null
        val amount = lines.firstNotNullOfOrNull { amountLine.matchEntire(it)?.groupValues?.get(1)?.let(::integer) } ?: return null
        val price = lines.firstNotNullOfOrNull { priceLine.matchEntire(it)?.groupValues?.get(1)?.let(::decimal) } ?: return null
        val progress = lines.firstNotNullOfOrNull(filledLine::matchEntire)
        val full = progress?.groupValues?.get(2) == "100%!"
        val filledAmount = if (full) amount else progress?.groupValues?.get(1)?.let(SkyBlockNumbers::parseCompactNumber)?.toInt() ?: 0
        val claimable = lines.any(claimLine::matches)
        return Order(orderType(typeText), product, amount, price, filledAmount.coerceIn(0, amount), full, claimable)
    }

    fun parseChat(message: String): ChatUpdate? {
        val text = cleanText(message)
        setup.matchEntire(text)?.destructured?.let { (type, amount, product, coins) ->
            return ChatUpdate.Setup(orderType(type), product, integer(amount) ?: return null, decimal(coins) ?: return null)
        }
        filled.matchEntire(text)?.destructured?.let { (type, amount, product) ->
            return ChatUpdate.Filled(orderType(type), product, integer(amount) ?: return null)
        }
        claimedBuy.matchEntire(text)?.destructured?.let { (amount, product, _, each) ->
            return ChatUpdate.Claimed(OrderType.BUY, product, integer(amount) ?: return null, compact(each) ?: return null)
        }
        claimedSell.matchEntire(text)?.destructured?.let { (coins, amount, product, each) ->
            val count = integer(amount) ?: return null
            val price = compact(each) ?: return null
            val multiplier = if (coins.last().isDigit() && each.last().isDigit()) {
                decimal(coins)?.let { sellMultiplier(it, count, price) }
            } else null
            return ChatUpdate.Claimed(OrderType.SELL, product, count, price, multiplier)
        }
        sellCancelled.matchEntire(text)?.destructured?.let { (amount, product) ->
            return ChatUpdate.SellCancelled(product, integer(amount) ?: return null)
        }
        buyCancelled.matchEntire(text)?.destructured?.let { (coins) ->
            return ChatUpdate.BuyCancelled(compact(coins) ?: return null)
        }
        return null
    }

    private fun sellMultiplier(net: Double, count: Int, price: Double): Double? {
        val gross = count * price
        val uncertainty = if (price >= 1_000) (count + 1.0) / 2 else 1.0
        if (gross < 2_000 * uncertainty || net !in gross * 0.9..gross) return null
        return listOf(0.9875, 0.98875, 0.99).firstOrNull { abs(gross * it - net) <= uncertainty }
            ?: ((net + uncertainty) / gross).coerceAtMost(1.0)
    }

    fun apply(orders: List<Order>, update: ChatUpdate, sellMultiplier: Double? = null): List<Order> = when (update) {
        is ChatUpdate.Setup -> {
            val unit = update.totalCoins / update.amount
            if (update.type == OrderType.BUY) {
                orders + Order(update.type, update.product, update.amount, unit)
            } else {
                val price = round(unit / (sellMultiplier ?: 0.9875) * 10) / 10
                val minimum = ceil((update.totalCoins - 1.0) * 10 / update.amount / (sellMultiplier ?: 0.99)) / 10
                orders + Order(update.type, update.product, update.amount, price, minimumPrice = minOf(price, minimum))
            }
        }
        is ChatUpdate.Filled -> {
            val open = orders.indices.filter { orders[it].type == update.type && orders[it].product == update.product && !orders[it].full }
            val index = open.filter { orders[it].amount == update.amount }.ifEmpty { open }
                .minByOrNull { if (update.type == OrderType.BUY) -orders[it].pricePerUnit else orders[it].pricePerUnit }
            if (index == null) orders else orders.replaced(index) { it.copy(filled = it.amount, full = true, claimable = true) }
        }
        is ChatUpdate.Claimed -> {
            val candidates = orders.withIndex().filter { (_, order) -> order.type == update.type && order.product == update.product }
            val index = candidates.minByOrNull { (_, order) -> abs(order.pricePerUnit - update.pricePerUnit) }?.index
            if (index == null) {
                orders
            } else {
                val order = orders[index]
                if (order.full || update.amount >= order.amount) {
                    orders.filterIndexed { position, _ -> position != index }
                } else {
                    orders.replaced(index) {
                        it.copy(amount = it.amount - update.amount, filled = (it.filled - update.amount).coerceAtLeast(0), claimable = false)
                    }
                }
            }
        }
        is ChatUpdate.SellCancelled -> {
            val index = orders.indexOfFirst { it.type == OrderType.SELL && it.product == update.product && it.amount - it.filled == update.amount }
                .takeIf { it >= 0 } ?: orders.indexOfFirst { it.type == OrderType.SELL && it.product == update.product }
            if (index < 0) orders else orders.filterIndexed { position, _ -> position != index }
        }
        is ChatUpdate.BuyCancelled -> {
            val index = orders.withIndex()
                .filter { (_, order) -> order.type == OrderType.BUY && !order.full }
                .minByOrNull { (_, order) -> abs((order.amount - order.filled) * order.pricePerUnit - update.refundCoins) }?.index
            if (index == null) orders else orders.filterIndexed { position, _ -> position != index }
        }
    }

    fun competingPrice(type: OrderType, quote: BazaarPrice?): Double? {
        if (quote == null) return null
        return when (type) {
            OrderType.BUY -> quote.bestBid?.let(EconomyPrices::positivePrice) ?: EconomyPrices.positivePrice(quote.sellPrice)
            OrderType.SELL -> quote.bestAsk?.let(EconomyPrices::positivePrice) ?: EconomyPrices.positivePrice(quote.buyPrice)
        }
    }

    fun isOutdated(type: OrderType, pricePerUnit: Double, quote: BazaarPrice?): Boolean {
        if (EconomyPrices.positivePrice(pricePerUnit) == null) return false
        val market = competingPrice(type, quote) ?: return false
        return when (type) {
            OrderType.BUY -> market > pricePerUnit + PRICE_TOLERANCE
            OrderType.SELL -> market < pricePerUnit - PRICE_TOLERANCE
        }
    }

    fun isOutdated(order: Order, quote: BazaarPrice?): Boolean = !order.full && isOutdated(order.type, order.minimumPrice, quote)

    fun orderType(name: String): OrderType = if (name.startsWith("BUY", ignoreCase = true)) OrderType.BUY else OrderType.SELL

    fun hudLine(order: Order, outdated: Boolean): HudLine {
        val status = when {
            order.full -> HudSpan("filled", HudText.GOOD)
            outdated -> HudSpan(if (order.type == OrderType.BUY) "outbid" else "undercut", HudText.BAD)
            order.filled > 0 -> HudSpan("${(order.filled * 100.0 / order.amount).roundToInt()}%", HudText.WARN)
            else -> null
        }
        val product = HudItems.idOf(order.product)
        return HudLine(listOfNotNull(
            HudSpan(order.type.label, order.type.color),
            HudSpan(" ${formatInteger(order.amount)}x ", HudText.VALUE),
            HudSpan("${order.product} ", HudItems.color(product, HudText.VALUE)),
            HudSpan(formatPrice(order.pricePerUnit), HudText.COINS),
            status?.let { HudSpan(" ${it.text}", it.color) },
        ), HudItems.icon(product))
    }

    fun alertText(order: Order, quote: BazaarPrice? = null): String = "${alertTitle(order)}: ${alertDetail(order, quote)}"

    fun alertTitle(order: Order): String = if (order.type == OrderType.BUY) "buy order outbid" else "sell offer undercut"

    fun alertDetail(order: Order, quote: BazaarPrice? = null): String {
        val market = competingPrice(order.type, quote)
        val delta = if (market != null) " (${formatPrice(order.pricePerUnit)} -> ${formatPrice(market)})" else ""
        return "${order.product}$delta"
    }

    private fun formatPrice(price: Double): String = if (price >= 10_000.0) formatCoins(price) else
        formatDecimal(price, 1)

    private inline fun List<Order>.replaced(index: Int, change: (Order) -> Order): List<Order> =
        mapIndexed { position, order -> if (position == index) change(order) else order }

    private fun integer(text: String): Int? = SkyBlockNumbers.parseGroupedLong(text)?.takeIf { it in 1..Int.MAX_VALUE }?.toInt()

    private fun decimal(text: String): Double? = SkyBlockNumbers.parseGroupedDouble(text)?.takeIf { it > 0.0 }

    private fun compact(text: String): Double? = SkyBlockNumbers.parseCompactNumber(text)?.takeIf { it > 0.0 }

    private const val PRICE_TOLERANCE = 0.05
}
