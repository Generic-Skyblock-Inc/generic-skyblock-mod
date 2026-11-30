package dev.gsm.features.economy

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal sealed interface AuctionTime {
    data class Remaining(val text: String) : AuctionTime
    data object EndingSoon : AuctionTime
    data object Ended : AuctionTime
}

internal data class AuctionListing(
    val price: Long,
    val bin: Boolean,
    val bids: Int,
    val time: AuctionTime?,
    val seller: String?,
)

internal data class AuctionPage(val current: Int, val total: Int)

internal data class ListingIdentity(val item: String, val name: String, val loreHash: Int)

internal object FancyAuctionHouseLogic {
    const val ROWS = 6
    const val PREVIOUS_PAGE = 46
    const val RESET_FILTERS = 47
    const val SEARCH = 48
    const val BACK = 49
    const val SORT = 50
    const val RARITY = 51
    const val BIN_FILTER = 52
    const val NEXT_PAGE = 53
    val FILTER_BUTTONS = listOf(SORT, RARITY, BIN_FILTER)
    val LISTING_SLOTS: List<Int> = (1..4).flatMap { row -> (2..7).map { column -> row * 9 + column } }
    val CATEGORY_SLOTS: List<Int> = (0 until ROWS).map { it * 9 }

    private const val SELECTED_MARKER = '▶'
    private val buyItNow = Regex("""^Buy it now: ([\d,]+) coins?$""", RegexOption.IGNORE_CASE)
    private val startingBid = Regex("""^Starting bid: ([\d,]+) coins?$""", RegexOption.IGNORE_CASE)
    private val topBid = Regex("""^Top bid: ([\d,]+) coins?$""", RegexOption.IGNORE_CASE)
    private val bidCount = Regex("""^Bids: ([\d,]+) bids?$""", RegexOption.IGNORE_CASE)
    private val endsIn = Regex("""^Ends in: (.+)$""", RegexOption.IGNORE_CASE)
    private val seller = Regex("""^Seller: (?:\[[^\]]+] )?(\S+)""", RegexOption.IGNORE_CASE)
    private val page = Regex("""\(([\d,]+)/([\d,]+)\)""")
    private val filtered = Regex("""^Filtered: (.*)$""", RegexOption.IGNORE_CASE)

    fun isBrowser(title: String, rows: Int): Boolean {
        if (rows != ROWS) return false
        val clean = stripFormatting(title).trim()
        return clean.equals("Auctions Browser", ignoreCase = true) || clean.startsWith("Auctions: ", ignoreCase = true)
    }

    fun listing(lore: List<String>): AuctionListing? {
        var price: Long? = null
        var bin = false
        var bids = 0
        var time: AuctionTime? = null
        var sellerName: String? = null
        for (raw in lore) {
            val line = stripFormatting(raw).trim()
            buyItNow.find(line)?.let {
                price = SkyBlockNumbers.parseGroupedLong(it.groupValues[1])
                bin = true
            }
            startingBid.find(line)?.let { if (price == null) price = SkyBlockNumbers.parseGroupedLong(it.groupValues[1]) }
            topBid.find(line)?.let { price = SkyBlockNumbers.parseGroupedLong(it.groupValues[1]) }
            bidCount.find(line)?.let {
                bids = SkyBlockNumbers.parseGroupedLong(it.groupValues[1])?.coerceIn(0, Int.MAX_VALUE.toLong())?.toInt() ?: 0
            }
            endsIn.find(line)?.let { time = AuctionTime.Remaining(it.groupValues[1].trim()) }
            if (line.equals("Ending Soon", ignoreCase = true)) time = AuctionTime.EndingSoon
            if (line.endsWith("Ended!", ignoreCase = true)) time = AuctionTime.Ended
            seller.find(line)?.let { sellerName = it.groupValues[1] }
        }
        return price?.let { AuctionListing(it, bin, bids, time, sellerName) }
    }

    fun identity(item: String, name: String, lore: List<String>): ListingIdentity =
        ListingIdentity(item, name, lore.filterNot { endsIn.containsMatchIn(stripFormatting(it).trim()) }.hashCode())

    fun page(lore: List<String>): AuctionPage? {
        val line = lore.firstOrNull()?.let(::stripFormatting) ?: return null
        val match = page.find(line) ?: return null
        val current = SkyBlockNumbers.parseGroupedLong(match.groupValues[1])?.toInt() ?: return null
        val total = SkyBlockNumbers.parseGroupedLong(match.groupValues[2])?.toInt() ?: return null
        return AuctionPage(current, total).takeIf { total >= 1 && current in 1..total }
    }

    fun selectedOption(lore: List<String>): String? = lore.firstNotNullOfOrNull { raw ->
        val line = stripFormatting(raw).trim()
        if (line.firstOrNull() != SELECTED_MARKER) null else line.drop(1).trim().takeIf(String::isNotEmpty)
    }

    fun searchFilter(lore: List<String>): String? = lore.firstNotNullOfOrNull { raw ->
        filtered.find(stripFormatting(raw).trim())?.groupValues?.get(1)?.trim()?.takeIf(String::isNotEmpty)
    }

    fun isSelectedCategory(lore: List<String>): Boolean {
        for (raw in lore.asReversed()) {
            val line = stripFormatting(raw).lowercase()
            if ("currently" in line) return true
            if ("click" in line) return false
        }
        return false
    }

    fun timeLabel(time: AuctionTime?): String? = when (time) {
        is AuctionTime.Remaining -> time.text
        AuctionTime.EndingSoon -> "ending soon"
        AuctionTime.Ended -> "ended"
        null -> null
    }

    fun gridColumns(availableWidth: Int, cardWidth: Int, gap: Int, maxColumns: Int): Int =
        ((availableWidth + gap) / (cardWidth + gap)).coerceIn(1, maxColumns)
}
