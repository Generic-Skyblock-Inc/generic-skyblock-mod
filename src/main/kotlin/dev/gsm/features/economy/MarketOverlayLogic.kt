package dev.gsm.features.economy

import dev.gsm.core.data.PriceService.BazaarPrice
import dev.gsm.core.data.PriceService.Snapshot
import dev.gsm.core.skyblock.SkyBlockItemUtil.Metadata
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDecimal
import java.lang.ref.WeakReference
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal object MarketOverlayLogic {
    enum class Menu { AUCTION, MANAGE_AUCTIONS, BAZAAR }
    enum class AuctionPriceKind { BIN, TOP_BID, STARTING_BID }
    enum class Deal { UNDERPRICED, FAIR, OVERPRICED }
    enum class AuctionStatus { SOLD, EXPIRED, ACTIVE }
    enum class OrderStatus { FILLED, PARTIALLY_FILLED, OUTDATED, EXPIRING, EXPIRED }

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
        val showValueBreakdown: Boolean,
        val ownOrdersOnly: Boolean = false,
        val playerName: String? = null,
        val itemValueText: String = DEFAULT_ITEM_VALUE_TEXT,
    )
    data class Highlight(val color: Int, val label: String, val badge: String = label)
    enum class Tone { LABEL, COINS, CHEAPER, PRICIER, MUTED, FORMATTED }
    data class TooltipSpan(val text: String, val tone: Tone)
    data class TooltipLine(val spans: List<TooltipSpan>) {
        val plain: String get() = spans.joinToString("") { it.text }
    }
    data class ItemValue(val coins: Double, val breakdown: List<TooltipLine>)
    data class SlotAnalysis(val highlight: Highlight?, val tooltip: List<TooltipLine>, val showsItemValue: Boolean = false)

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

        fun analysis(
            slot: Int,
            item: Metadata,
            count: Int,
            maxStackSize: Int,
            isLiveOutdated: (String, Boolean, Double) -> Boolean = { _, _, _ -> false },
            upgradedValue: () -> ItemValue? = { null },
        ): SlotAnalysis {
            slots[slot]?.takeIf { it.item === item && it.count == count && it.maxStackSize == maxStackSize }
                ?.let { return it.analysis }
            val (market, prices, settings) = checkNotNull(context)
            val itemValue = if (market != Menu.BAZAAR && count == 1) upgradedValue() else null
            val value = analyze(market, item, count, maxStackSize, prices, settings, itemValue, isLiveOutdated)
            slots[slot] = Entry(item, count, maxStackSize, value)
            return value
        }
    }

    const val DEFAULT_ITEM_VALUE_TEXT = "&7Item value: &6{price} coins"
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
    private val bazaarExpired = Regex("Expired!?", RegexOption.IGNORE_CASE)
    private val bazaarExpiring = Regex("Expires in .+", RegexOption.IGNORE_CASE)
    private val orderFill = Regex("Filled: ($FILL_AMOUNT)\\s*/\\s*($FILL_AMOUNT)(?:\\s+\\(?([0-9]+(?:\\.[0-9]+)?)%[)!]?)?", RegexOption.IGNORE_CASE)
    private val orderOwner = Regex("(?:By|Seller):\\s*(?:\\[[^]]+]\\s*)?(\\w{1,16})", RegexOption.IGNORE_CASE)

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

    private fun readBazaarOrderStatus(name: String, lore: List<String>, liveOutdated: Boolean = false): OrderStatus? {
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
            lore.any(bazaarExpired::matches) -> OrderStatus.EXPIRED
            liveOutdated || lore.any(outdated::matches) -> OrderStatus.OUTDATED
            partial -> OrderStatus.PARTIALLY_FILLED
            lore.any(bazaarExpiring::matches) -> OrderStatus.EXPIRING
            else -> null
        }
    }

    fun orderOwner(lore: List<String>): String? = readOrderOwner(lore.map(::cleanText))

    private fun readOrderOwner(lore: List<String>): String? =
        lore.firstNotNullOfOrNull { orderOwner.matchEntire(it)?.groupValues?.get(1) }

    private fun isOwnedByOther(lore: List<String>, playerName: String?): Boolean {
        val self = playerName?.takeIf { it.isNotBlank() } ?: return false
        val owner = readOrderOwner(lore) ?: return false
        return !owner.equals(self, ignoreCase = true)
    }

    private fun analyze(
        menu: Menu,
        item: Metadata,
        count: Int,
        maxStackSize: Int,
        prices: Snapshot,
        settings: Settings,
        itemValue: ItemValue?,
        isLiveOutdated: (String, Boolean, Double) -> Boolean,
    ): SlotAnalysis {
        val lore = item.lore.map(::cleanText)
        val listing = if (menu != Menu.BAZAAR) readAuctionPrice(lore) else null
        val lowestBin = item.priceId?.let(prices::lowestBinQuote)
        val listedUnitPrice = listing?.let { it.coins / count.coerceAtLeast(1) }
        val binPercent = if (listedUnitPrice != null && lowestBin != null) percentFromReference(listedUnitPrice, lowestBin) else null
        val valuePercent = if (listedUnitPrice != null && itemValue != null) percentFromReference(listedUnitPrice, itemValue.coins) else null
        val percent = valuePercent ?: binPercent
        val skipOtherOwner = settings.ownOrdersOnly && isOwnedByOther(lore, settings.playerName)
        val highlight = when (menu) {
            Menu.AUCTION -> if (settings.highlightDeals && listing?.kind == AuctionPriceKind.BIN && percent != null) {
                when (classifyDeal(percent, settings.underpricedPct, settings.overpricedPct)) {
                    Deal.UNDERPRICED -> Highlight(GREEN, "${percent.roundToInt()}%", "${-percent.roundToInt()}%")
                    Deal.OVERPRICED -> Highlight(RED, "+${percent.roundToInt()}%", "${percent.roundToInt()}%")
                    Deal.FAIR -> null
                }
            } else null
            Menu.MANAGE_AUCTIONS -> if (settings.highlightOrders && !skipOtherOwner) {
                when (readAuctionStatus(lore, listing)) {
                    AuctionStatus.SOLD -> Highlight(GREEN, "Sold")
                    AuctionStatus.EXPIRED -> Highlight(RED, "Expired")
                    AuctionStatus.ACTIVE -> Highlight(CYAN, "Active")
                    null -> null
                }
            } else null
            Menu.BAZAAR -> if (settings.highlightOrders && !skipOtherOwner) {
                val cleanName = cleanText(item.displayName)
                val orderMatch = orderName.matchEntire(cleanName)
                val liveOutdated = if (orderMatch != null) {
                    val isBuy = orderMatch.groupValues[1] == "BUY"
                    val product = orderMatch.groupValues[2]
                    val unitPrice = readBazaarPrice(lore)
                    unitPrice != null && isLiveOutdated(product, isBuy, unitPrice)
                } else false
                when (readBazaarOrderStatus(cleanName, lore, liveOutdated)) {
                    OrderStatus.FILLED -> Highlight(GREEN, "Filled")
                    OrderStatus.PARTIALLY_FILLED -> Highlight(YELLOW, "Partial")
                    OrderStatus.OUTDATED -> Highlight(ORANGE, "Outdated")
                    OrderStatus.EXPIRING -> Highlight(YELLOW, "Expiring")
                    OrderStatus.EXPIRED -> Highlight(RED, "Expired")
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
                add(line(label("Price per unit: "), coins("${formatAmount(listing.coins / count)} coins")))
            }
            if (quote != null) {
                if (settings.showSpread) {
                    bazaarSpread(quote)?.let { spread ->
                        add(line(
                            label("Bazaar spread: "), coins("${formatAmount(spread.coins)} coins"),
                            label(" (${formatAmount(spread.marginPct)}% before tax)"),
                        ))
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
                    EconomyPrices.positivePrice(unitPrice * 64)?.let { add(listedStack(64, it)) }
                    if (isEnchanted(item)) {
                        EconomyPrices.positivePrice(unitPrice * 160)?.let { add(listedStack(160, it)) }
                    }
                }
            }
            if (settings.showSpread && listing != null && listedUnitPrice != null) {
                val kind = when (listing.kind) {
                    AuctionPriceKind.BIN -> ""
                    AuctionPriceKind.TOP_BID -> "Top bid "
                    AuctionPriceKind.STARTING_BID -> "Starting bid "
                }
                if (valuePercent != null && itemValue != null) {
                    val text = fillPrice(settings.itemValueText, DEFAULT_ITEM_VALUE_TEXT, formatAmount(itemValue.coins))
                    add(line(TooltipSpan(text, Tone.FORMATTED)))
                    if (settings.showValueBreakdown) addAll(itemValue.breakdown)
                    add(comparison(kind, valuePercent, "item value", itemValue.coins, listedUnitPrice, count, quoteReference = false))
                } else if (binPercent != null && lowestBin != null) {
                    add(comparison(kind, binPercent, "lowest bin", lowestBin, listedUnitPrice, count, quoteReference = true))
                }
            }
        }
        val showsItemValue = settings.showSpread && listing != null && valuePercent != null
        return SlotAnalysis(highlight, tooltip, showsItemValue)
    }

    fun breakdownLine(text: String, value: String?): TooltipLine =
        if (value == null) TooltipLine(listOf(TooltipSpan(text, Tone.MUTED))) else line(label("${capitalizeLabel(text)}: "), coins(value))

    private fun comparison(
        kind: String, percent: Double, referenceName: String, reference: Double, unitPrice: Double, count: Int, quoteReference: Boolean,
    ): TooltipLine {
        val each = if (count > 1) " each" else ""
        val gap = formatAmount(abs(unitPrice - reference))
        val (difference, coinGap) = when {
            percent > 0.0 -> TooltipSpan("${formatPercent(percent)} above", Tone.PRICIER) to TooltipSpan("$gap more$each", Tone.PRICIER)
            percent < 0.0 -> TooltipSpan("${formatPercent(-percent)} below", Tone.CHEAPER) to TooltipSpan("$gap cheaper$each", Tone.CHEAPER)
            else -> label("same as") to null
        }
        val quote = if (quoteReference) listOf(label(" ("), coins("${formatAmount(reference)} coins"), label(")")) else emptyList()
        val gapSpans = if (coinGap == null) emptyList() else listOf(label(", "), coinGap)
        return TooltipLine(listOf(label(kind), difference, label(" $referenceName")).filter { it.text.isNotEmpty() } + quote + gapSpans)
    }

    private fun formatPercent(percent: Double): String = if (percent < 1.0) "<1%" else "${percent.roundToInt()}%"

    private fun isEnchanted(item: Metadata): Boolean =
        item.id?.startsWith("ENCHANTED_") == true || bazaarProductName(item.displayName).startsWith("Enchanted ")

    private fun formatBazaarStack(amount: Int, quote: BazaarPrice): TooltipLine = line(
        label("Bazaar x$amount: "), formatQuote(quote.sellPrice * amount), label(" sell / "),
        formatQuote(quote.buyPrice * amount), label(" buy"),
    )

    private fun formatQuote(total: Double): TooltipSpan =
        EconomyPrices.positivePrice(total)?.let { coins(formatAmount(it)) } ?: label("no price")

    private fun listedStack(amount: Int, total: Double): TooltipLine =
        line(label("x$amount at listed price: "), coins("${formatAmount(total)} coins"))

    private fun line(vararg spans: TooltipSpan): TooltipLine = TooltipLine(spans.filter { it.text.isNotEmpty() })

    private fun label(text: String) = TooltipSpan(text, Tone.LABEL)

    private fun coins(text: String) = TooltipSpan(text, Tone.COINS)

    private fun formatAmount(amount: Double): String = if (amount >= 10_000.0 || amount <= -10_000.0) {
        formatCoins(amount)
    } else {
        formatDecimal(amount, 2)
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
