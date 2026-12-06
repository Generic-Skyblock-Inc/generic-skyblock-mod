package dev.gsm.features.economy

import dev.gsm.features.economy.MarketOverlayLogic.AuctionStatus
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ShortTimeUnit
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.cleanText
import dev.gsm.util.formatCoins
import dev.gsm.util.formatShortDuration
import dev.gsm.util.sumDurationTokens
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

    fun isCreateBinMenu(title: String): Boolean = cleanText(title) == CREATE_BIN_TITLE

    fun isPriceSign(lines: List<String>): Boolean = lines.size >= 4 && lines.subList(1, 4).map(::cleanText) == priceSignLines

    fun underbid(price: Double): Long? = underbid(price, 0.0)

    fun underbid(price: Double, percent: Double): Long? {
        if (!price.isFinite() || price < 2.0 || price >= Long.MAX_VALUE.toDouble()) return null
        if (percent > 0.0 && percent < 100.0) {
            return floor(price * (1.0 - percent / 100.0)).toLong().coerceIn(1L, floor(price).toLong() - 1)
        }
        return floor(price).toLong() - 1
    }

    fun parseChat(message: String): ChatUpdate? {
        val text = cleanText(message)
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
        val remaining = lore.firstNotNullOfOrNull { endsIn.matchEntire(cleanText(it))?.groupValues?.get(1) }?.let(::durationMillis)
        val endsAt = remaining?.takeIf { it >= 0 && now <= Long.MAX_VALUE - it }?.let { now + it }
        val current = if (status == AuctionStatus.ACTIVE && remaining == 0L) AuctionStatus.EXPIRED else status
        return OwnAuction(cleanText(name), price, endsAt, current)
    }

    fun durationMillis(text: String): Long? = sumDurationTokens(durationPart.findAll(text))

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

    fun hudLine(auction: OwnAuction, now: Long): HudLine {
        val status = when (auction.status) {
            AuctionStatus.SOLD -> HudSpan("sold", HudText.GOOD)
            AuctionStatus.EXPIRED -> HudSpan("expired", HudText.BAD)
            AuctionStatus.ACTIVE -> auction.endsAt?.let { HudSpan(shortDuration(it - now), HudText.AQUA) } ?: HudSpan("active", HudText.GOOD)
        }
        return HudLine(listOf(
            HudSpan("${auction.item} ", HudText.VALUE),
            HudSpan(formatCoins(auction.price), HudText.COINS),
            HudSpan(" ${status.text}", status.color),
        ))
    }

    fun shortDuration(millis: Long): String {
        val seconds = millis.coerceAtLeast(0) / 1000
        return if (seconds < 60) "${seconds}s" else formatShortDuration(seconds, smallest = ShortTimeUnit.MINUTES)
    }

    private fun sameItem(listed: String, sold: String): Boolean {
        val a = itemKey(listed)
        val b = itemKey(sold)
        return a.isNotEmpty() && b.isNotEmpty() && (a == b || a.contains(b) || b.contains(a))
    }

    private fun itemKey(name: String): String =
        name.lowercase().filter { it.isLetterOrDigit() || it == ' ' }.split(' ').filter(String::isNotEmpty).joinToString(" ")
}
