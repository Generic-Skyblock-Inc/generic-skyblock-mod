package dev.gsm.features.economy

import dev.gsm.features.economy.MarketOverlayLogic.AuctionStatus
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlin.math.floor

internal object AuctionHelpersLogic {
    @Serializable
    data class OwnAuction(val item: String, val price: Double, val endsAt: Long?, val status: AuctionStatus)

    sealed interface ChatUpdate {
        data class Sold(val buyer: String, val item: String, val price: Double) : ChatUpdate
        data class Outbid(val bidder: String, val item: String, val amount: Double) : ChatUpdate
    }

    private const val CREATE_BIN_TITLE = "Create BIN Auction"
    private const val NUMBER = "[0-9][0-9,]*(?:\\.[0-9]+)?"
    private val sold = Regex("\\[Auction] (?:\\[[^]]+] )?(\\S+) bought (.+) for ($NUMBER) coins(?: CLICK)?")
    private val outbid = Regex("\\[Auction] (?:\\[[^]]+] )?(\\S+) outbid you by ($NUMBER) coins for (.+?)(?: CLICK)?")
    private val endsIn = Regex("Ends in: (.+)")
    private val durationPart = Regex("(\\d+)([dhms])")
    private val priceSignLines = listOf("^^^^^^^^^^^^^^^", "Your auction", "starting bid")

    fun isCreateBinMenu(title: String): Boolean = clean(title) == CREATE_BIN_TITLE

    fun isPriceSign(lines: List<String>): Boolean = lines.size >= 4 && lines.subList(1, 4).map(::clean) == priceSignLines

    fun underbid(price: Double): Long? {
        if (!price.isFinite() || price < 2.0) return null
        return floor(price).toLong() - 1
    }

    fun parseChat(message: String): ChatUpdate? {
        val text = clean(message)
        sold.matchEntire(text)?.destructured?.let { (buyer, item, price) ->
            return ChatUpdate.Sold(buyer, item, SkyBlockNumbers.parseGroupedDouble(price) ?: return null)
        }
        outbid.matchEntire(text)?.destructured?.let { (bidder, amount, item) ->
            return ChatUpdate.Outbid(bidder, item, SkyBlockNumbers.parseGroupedDouble(amount) ?: return null)
        }
        return null
    }

    fun parseOwnAuction(name: String, lore: List<String>, now: Long): OwnAuction? {
        val status = MarketOverlayLogic.auctionStatus(lore) ?: return null
        val price = MarketOverlayLogic.auctionPrice(lore)?.coins ?: return null
        val remaining = lore.firstNotNullOfOrNull { endsIn.matchEntire(clean(it))?.groupValues?.get(1) }?.let(::durationMillis)
        val endsAt = remaining?.let { now + it }
        val current = if (status == AuctionStatus.ACTIVE && remaining == 0L) AuctionStatus.EXPIRED else status
        return OwnAuction(clean(name), price, endsAt, current)
    }

    fun durationMillis(text: String): Long? {
        val parts = durationPart.findAll(text).toList()
        if (parts.isEmpty()) return null
        return parts.sumOf { part ->
            val amount = part.groupValues[1].toLong()
            when (part.groupValues[2]) {
                "d" -> amount * 86_400_000
                "h" -> amount * 3_600_000
                "m" -> amount * 60_000
                else -> amount * 1_000
            }
        }
    }

    fun markSold(auctions: List<OwnAuction>, update: ChatUpdate.Sold): List<OwnAuction> {
        val active = auctions.withIndex().filter { (_, auction) -> auction.status == AuctionStatus.ACTIVE && sameItem(auction.item, update.item) }
        val match = active.firstOrNull { (_, auction) -> auction.price == update.price } ?: active.firstOrNull() ?: return auctions
        return auctions.mapIndexed { index, auction -> if (index == match.index) auction.copy(status = AuctionStatus.SOLD) else auction }
    }

    fun expire(auctions: List<OwnAuction>, now: Long): List<OwnAuction> = auctions.map { auction ->
        if (auction.status == AuctionStatus.ACTIVE && auction.endsAt != null && auction.endsAt <= now) {
            auction.copy(status = AuctionStatus.EXPIRED)
        } else auction
    }

    fun hudLine(auction: OwnAuction, now: Long): String {
        val status = when (auction.status) {
            AuctionStatus.SOLD -> "sold"
            AuctionStatus.EXPIRED -> "expired"
            AuctionStatus.ACTIVE -> auction.endsAt?.let { shortDuration(it - now) } ?: "active"
        }
        return "${auction.item} ${formatCoins(auction.price)} $status"
    }

    fun shortDuration(millis: Long): String {
        val seconds = millis.coerceAtLeast(0) / 1000
        val days = seconds / 86_400
        val hours = seconds % 86_400 / 3_600
        val minutes = seconds % 3_600 / 60
        return when {
            days > 0 -> "${days}d ${hours}h"
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m"
            else -> "${seconds}s"
        }
    }

    private fun sameItem(listed: String, sold: String): Boolean {
        val a = itemKey(listed)
        val b = itemKey(sold)
        return a.isNotEmpty() && b.isNotEmpty() && (a == b || a.contains(b) || b.contains(a))
    }

    private fun itemKey(name: String): String =
        name.lowercase().filter { it.isLetterOrDigit() || it == ' ' }.split(' ').filter(String::isNotEmpty).joinToString(" ")

    private fun clean(text: String) = stripFormatting(text).trim()
}
