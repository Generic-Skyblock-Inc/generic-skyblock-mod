package dev.gsm.features.economy

import dev.gsm.core.data.PriceService.BazaarPrice
import dev.gsm.core.data.PriceService.Snapshot
import dev.gsm.core.skyblock.SkyBlockItemUtil.Metadata
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText
import dev.gsm.util.formatCoins
import java.lang.ref.WeakReference
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

internal object MarketOverlayLogic {
    enum class Menu { AUCTION, MANAGE_AUCTIONS, BAZAAR }
    enum class AuctionPriceKind { BIN, TOP_BID, STARTING_BID }
    enum class Deal { UNDERPRICED, FAIR, OVERPRICED }
    enum class AuctionStatus { SOLD, EXPIRED, ACTIVE }
    enum class OrderStatus { FILLED, PARTIALLY_FILLED, OUTDATED }

    data class AuctionPrice(val coins: Double, val kind: AuctionPriceKind)
    data class BazaarSpread(val coins: Double, val marginPct: Double)
    data class Settings(
        val highlightDeals: Boolean,
        val underpricedPct: Double,
        val overpricedPct: Double,
        val highlightOrders: Boolean,
        val showSpread: Boolean,
        val showStackValues: Boolean,
        val showUnitPrice: Boolean,
    )
    data class Highlight(val color: Int, val label: String, val badge: String = label)
    data class SlotAnalysis(val highlight: Highlight?, val tooltip: List<String>)

    class Cache {
        private data class Entry(val item: Metadata, val count: Int, val maxStackSize: Int, val analysis: SlotAnalysis)
        private data class Context(val menu: Menu, val prices: Snapshot, val settings: Settings)

        private var screen = WeakReference<Any>(null)
        private var currentMenu: Menu? = null
        private var context: Context? = null
        private val slots = mutableMapOf<Int, Entry>()

        fun prepare(scope: Any, prices: Snapshot, settings: Settings, title: () -> String): Menu? {
            if (screen.get() !== scope) {
                screen = WeakReference(scope)
                currentMenu = menu(title())
                context = null
                slots.clear()
            }
            val market = currentMenu ?: return null
            if (context?.prices?.snapshotVersion != prices.snapshotVersion || context?.settings != settings) {
                context = Context(market, prices, settings)
                slots.clear()
            }
            return market
        }

        fun analysis(slot: Int, item: Metadata, count: Int, maxStackSize: Int): SlotAnalysis {
            slots[slot]?.takeIf { it.item === item && it.count == count && it.maxStackSize == maxStackSize }
                ?.let { return it.analysis }
            val (market, prices, settings) = checkNotNull(context)
            val value = analyze(market, item, count, maxStackSize, prices, settings)
            slots[slot] = Entry(item, count, maxStackSize, value)
            return value
        }
    }

    private const val GREEN = 0x55FF55
    private const val RED = 0xFF5555
    private const val CYAN = 0x55FFFF
    private const val YELLOW = 0xFFFF55
    private const val ORANGE = 0xFFAA00
    private const val INTEGER = "(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)"
    private const val DECIMAL = "$INTEGER(?:\\.[0-9]+)?"
    private const val FILL_AMOUNT = "$DECIMAL[kKmM]?"
    private val auctionTitle = Regex("Auctions Browser|Co-op Auction House|Auction House|Your Bids|BIN Auction View|Auction View|Auctions:.*")
    private val bazaarTitle = Regex(
        "Bazaar ➜(?: .*)?|Your Bazaar Orders|Co-op Bazaar Orders|Order options|Confirm Buy Order|Confirm Instant Buy|Confirm Sell Offer|" +
            "How many do you want\\?|How much do you want to pay\\?|At what price are you selling\\?",
    )
    private val auctionPrice = Regex("(Buy it now|Top bid|Starting bid): ($INTEGER) coins", RegexOption.IGNORE_CASE)
    private val listedBazaarPrice = Regex("Price per unit: ($DECIMAL) coins", RegexOption.IGNORE_CASE)
    private val eachBazaarPrice = Regex("(?<![0-9.,])($DECIMAL) coins each\\b", RegexOption.IGNORE_CASE)
    private val sold = Regex("(?:Status: )?Sold!?|Sold for:? $INTEGER coins[.!]?|Buyer: (?!None$)(?:\\[[^]]+] )?\\w{1,16}", RegexOption.IGNORE_CASE)
    private val expired = Regex("(?:Status: )?Expired!?|(?:Auction |This auction (?:has )?)expired[.!]?", RegexOption.IGNORE_CASE)
    private val active = Regex("(?:Status: )?Active!?|Ends in: .+|Time left: .+", RegexOption.IGNORE_CASE)
    private val orderName = Regex("(BUY|SELL) (.+)")
    private val filled = Regex("(?:Status: )?(?:Fully )?Filled!?|Filled: 100%!?", RegexOption.IGNORE_CASE)
    private val partiallyFilled = Regex("(?:Status: )?Partially filled!?", RegexOption.IGNORE_CASE)
    private val outdated = Regex("(?:Status: )?(?:Undercut|Outdated|Outbid)[.!]?|(?:Your |This )?(?:order|offer) (?:has been |was |is )(?:undercut|outdated|outbid)[.!]?", RegexOption.IGNORE_CASE)
    private val orderFill = Regex("Filled: ($FILL_AMOUNT)\\s*/\\s*($FILL_AMOUNT)(?:\\s+\\(?([0-9]+(?:\\.[0-9]+)?)%[)!]?)?", RegexOption.IGNORE_CASE)

    fun menu(title: String): Menu? {
        val cleanTitle = cleanText(title)
        return when {
            cleanTitle == "Manage Auctions" -> Menu.MANAGE_AUCTIONS
            auctionTitle.matches(cleanTitle) -> Menu.AUCTION
            bazaarTitle.matches(cleanTitle) -> Menu.BAZAAR
            else -> null
        }
    }

    fun auctionPrice(lore: List<String>): AuctionPrice? = readAuctionPrice(lore.map(::cleanText))

    private fun readAuctionPrice(lore: List<String>): AuctionPrice? {
        var bid: AuctionPrice? = null
        for (line in lore) {
            val match = auctionPrice.matchEntire(line) ?: continue
            val coins = price(match.groupValues[2]) ?: continue
            when (match.groupValues[1].lowercase(Locale.ROOT)) {
                "buy it now" -> return AuctionPrice(coins, AuctionPriceKind.BIN)
                "top bid" -> bid = AuctionPrice(coins, AuctionPriceKind.TOP_BID)
                "starting bid" -> if (bid == null) bid = AuctionPrice(coins, AuctionPriceKind.STARTING_BID)
            }
        }
        return bid
    }

    fun auctionStatus(lore: List<String>): AuctionStatus? {
        val lines = lore.map(::cleanText)
        return readAuctionStatus(lines, readAuctionPrice(lines))
    }

    private fun readAuctionStatus(lines: List<String>, listing: AuctionPrice?): AuctionStatus? {
        return when {
            lines.any(sold::matches) -> AuctionStatus.SOLD
            lines.any(expired::matches) -> AuctionStatus.EXPIRED
            lines.any(active::matches) || listing != null -> AuctionStatus.ACTIVE
            else -> null
        }
    }

    fun bazaarPricePerUnit(lore: List<String>): Double? = readBazaarPrice(lore.map(::cleanText))

    private fun readBazaarPrice(lore: List<String>): Double? {
        var eachPrice: Double? = null
        for (line in lore) {
            val listedPrice = listedBazaarPrice.matchEntire(line)?.groupValues?.get(1)?.let(::price)
            if (listedPrice != null) return listedPrice
            if (eachPrice == null) eachPrice = eachBazaarPrice.find(line)?.groupValues?.get(1)?.let(::price)
        }
        return eachPrice
    }

    fun bazaarProductName(name: String): String {
        val cleanName = cleanText(name)
        return orderName.matchEntire(cleanName)?.groupValues?.get(2) ?: cleanName
    }

    fun bazaarOrderStatus(name: String, lore: List<String>): OrderStatus? = readBazaarOrderStatus(cleanText(name), lore.map(::cleanText))

    private fun readBazaarOrderStatus(name: String, lore: List<String>): OrderStatus? {
        if (!orderName.matches(name)) return null
        var partial = false
        for (line in lore) {
            if (filled.matches(line)) return OrderStatus.FILLED
            if (partiallyFilled.matches(line)) partial = true
            val progress = orderFill.matchEntire(line) ?: continue
            val percent = progress.groups[3]?.value?.toDoubleOrNull()
            if (percent != null && percent !in 0.0..100.0) continue
            val quantity = SkyBlockNumbers.parseCompactNumber(progress.groupValues[1]) ?: continue
            val total = SkyBlockNumbers.parseCompactNumber(progress.groupValues[2])?.takeIf { it > 0.0 } ?: continue
            if (percent == 100.0 || (percent == null && quantity == total)) return OrderStatus.FILLED
            if ((percent != null && percent > 0.0) || quantity > 0.0) partial = true
        }
        return when {
            lore.any(outdated::matches) -> OrderStatus.OUTDATED
            partial -> OrderStatus.PARTIALLY_FILLED
            else -> null
        }
    }

    private fun analyze(menu: Menu, item: Metadata, count: Int, maxStackSize: Int, prices: Snapshot, settings: Settings): SlotAnalysis {
        val lore = item.lore.map(::cleanText)
        val listing = if (menu != Menu.BAZAAR) readAuctionPrice(lore) else null
        val lowestBin = item.marketId?.let(prices::lowestBinQuote)
        val listedUnitPrice = listing?.let { it.coins / count.coerceAtLeast(1) }
        val percent = if (listedUnitPrice != null && lowestBin != null) percentFromReference(listedUnitPrice, lowestBin) else null
        val highlight = when (menu) {
            Menu.AUCTION -> if (settings.highlightDeals && listing?.kind == AuctionPriceKind.BIN && percent != null) {
                when (classifyDeal(percent, settings.underpricedPct, settings.overpricedPct)) {
                    Deal.UNDERPRICED -> Highlight(GREEN, "${percent.roundToInt()}%", "${-percent.roundToInt()}")
                    Deal.OVERPRICED -> Highlight(RED, "+${percent.roundToInt()}%", "${percent.roundToInt()}")
                    Deal.FAIR -> null
                }
            } else null
            Menu.MANAGE_AUCTIONS -> if (settings.highlightOrders) {
                when (readAuctionStatus(lore, listing)) {
                    AuctionStatus.SOLD -> Highlight(GREEN, "sold")
                    AuctionStatus.EXPIRED -> Highlight(RED, "expired")
                    AuctionStatus.ACTIVE -> Highlight(CYAN, "active")
                    null -> null
                }
            } else null
            Menu.BAZAAR -> if (settings.highlightOrders) {
                when (readBazaarOrderStatus(cleanText(item.displayName), lore)) {
                    OrderStatus.FILLED -> Highlight(GREEN, "filled")
                    OrderStatus.PARTIALLY_FILLED -> Highlight(YELLOW, "partial")
                    OrderStatus.OUTDATED -> Highlight(ORANGE, "outdated")
                    null -> null
                }
            } else null
        }
        if (!settings.showSpread && !settings.showStackValues && !settings.showUnitPrice) return SlotAnalysis(highlight, emptyList())
        var quote = item.marketId?.let { EconomyPrices.bazaarQuote(prices, it) }
        if (quote == null && menu == Menu.BAZAAR) {
            quote = SkyBlockNumbers.candidateMarketIds(item.displayName).firstNotNullOfOrNull { EconomyPrices.bazaarQuote(prices, it) }
        }
        val tooltip = buildList {
            if (settings.showUnitPrice && listing != null && count > 1) {
                add("Price per unit: ${formatAmount(listing.coins / count)} coins")
            }
            if (quote != null) {
                if (settings.showSpread) {
                    bazaarSpread(quote)?.let { spread ->
                        add("Bazaar spread: ${formatAmount(spread.coins)} coins (${formatAmount(spread.marginPct)}% before tax)")
                    }
                }
                if (settings.showStackValues) {
                    add(formatBazaarStack(64, quote))
                    if (isEnchanted(item)) add(formatBazaarStack(160, quote))
                }
            } else if (settings.showStackValues) {
                val unitPrice = when {
                    menu == Menu.BAZAAR -> readBazaarPrice(lore)
                    listing != null && maxStackSize >= 64 && count > 0 -> listing.coins / count
                    else -> null
                }
                if (unitPrice != null) {
                    EconomyPrices.positivePrice(unitPrice * 64)?.let { add("x64 at listed price: ${formatAmount(it)} coins") }
                    if (isEnchanted(item)) {
                        EconomyPrices.positivePrice(unitPrice * 160)?.let { add("x160 at listed price: ${formatAmount(it)} coins") }
                    }
                }
            }
            if (settings.showSpread && listing != null && percent != null) {
                val kind = when (listing.kind) {
                    AuctionPriceKind.BIN -> "BIN"
                    AuctionPriceKind.TOP_BID -> "Top bid"
                    AuctionPriceKind.STARTING_BID -> "Starting bid"
                }
                val sign = if (percent > 0.0) "+" else ""
                add("$kind vs lowest BIN: $sign${formatAmount(percent)}%")
            }
        }
        return SlotAnalysis(highlight, tooltip)
    }

    private fun isEnchanted(item: Metadata): Boolean =
        item.id?.startsWith("ENCHANTED_") == true || bazaarProductName(item.displayName).startsWith("Enchanted ")

    private fun formatBazaarStack(amount: Int, quote: BazaarPrice): String =
        "Bazaar x$amount: ${formatQuote(quote.sellPrice * amount)} sell / ${formatQuote(quote.buyPrice * amount)} buy"

    private fun formatQuote(total: Double): String = EconomyPrices.positivePrice(total)?.let(::formatAmount) ?: "no price"

    private fun formatAmount(amount: Double): String = if (amount >= 10_000.0 || amount <= -10_000.0) {
        formatCoins(amount)
    } else {
        NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 2 }.format(amount)
    }

    fun percentFromReference(price: Double, reference: Double): Double? {
        if (!price.isFinite() || price <= 0.0 || !reference.isFinite() || reference <= 0.0) return null
        return (((price - reference) / reference) * 100.0).takeIf(Double::isFinite)
    }

    fun classifyDeal(percent: Double, underpricedThresholdPct: Double, overpricedThresholdPct: Double): Deal = when {
        percent <= -underpricedThresholdPct -> Deal.UNDERPRICED
        percent >= overpricedThresholdPct -> Deal.OVERPRICED
        else -> Deal.FAIR
    }

    fun bazaarSpread(quote: BazaarPrice): BazaarSpread? {
        val margin = percentFromReference(quote.buyPrice, quote.sellPrice) ?: return null
        return BazaarSpread(quote.buyPrice - quote.sellPrice, margin)
    }

    private fun price(text: String): Double? =
        SkyBlockNumbers.parseGroupedDouble(text)?.takeIf { it > 0.0 }
}
