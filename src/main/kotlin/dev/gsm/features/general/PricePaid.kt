package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.TooltipEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.economy.FancyAuctionHouseLogic
import dev.gsm.util.ClientFeedback
import dev.gsm.util.JsonFiles
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.network.chat.Component
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

internal class PricePaidStore(private val path: Path) {
    private var prices = emptyMap<String, Long>()

    fun load() {
        prices = JsonFiles.readRecoverable(path) { content, _ ->
            val decoded = JsonFiles.prettyJson.decodeFromString<Map<String, Long>>(content)
            require(decoded.keys.all(ItemProtectionStore::validUuid)) { "Invalid item uuid" }
            decoded
        }.orEmpty()
    }

    fun price(uuid: String?): Long? = uuid?.let(prices::get)

    fun record(uuid: String, price: Long) {
        require(ItemProtectionStore.validUuid(uuid) && price > 0)
        val next = prices + (uuid to price)
        JsonFiles.writeAtomic(path, "gsm-price-paid-", JsonFiles.prettyJson.encodeToString(next.toSortedMap()))
        prices = next
    }
}

@GsmFeature
internal object PricePaid : Feature(
    "price_paid", "Price Paid", "remembers what you paid for auction items and shows it in the tooltip", Category.ECONOMY,
    defaultEnabled = true,
) {
    private val store by lazy { PricePaidStore(with(GsmPaths.default) { resolveFile(pricePaidFile) }) }
    private val logger = LoggerFactory.getLogger(PricePaid::class.java)
    private var ready = false
    private var pending: PricePaidLogic.Viewed? = null

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            val screen = event.client.gui.screen() as? AbstractContainerScreen<*> ?: return@listen
            if (!GsmMod.skyBlock.inSkyBlock || !PricePaidLogic.isAuctionView(screen.title.string)) return@listen
            val stack = screen.menu.slots.getOrNull(PricePaidLogic.ITEM_SLOT)?.item ?: return@listen
            val metadata = SkyBlockItemUtil.metadata(stack)
            val uuid = metadata.uuid?.takeIf(ItemProtectionStore::validUuid) ?: return@listen
            val price = FancyAuctionHouseLogic.listing(metadata.lore)?.price ?: return@listen
            pending = PricePaidLogic.Viewed(uuid, stripFormatting(metadata.displayName).trim(), price, nowMs())
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !GsmMod.skyBlock.inSkyBlock) return@listen
            val viewed = pending ?: return@listen
            when (val outcome = PricePaidLogic.outcome(event.plain)) {
                null -> Unit
                PricePaidLogic.Outcome.Failed -> pending = null
                is PricePaidLogic.Outcome.Bought -> if (PricePaidLogic.matches(viewed, outcome, nowMs())) {
                    pending = null
                    record(viewed.uuid, outcome.price ?: viewed.price)
                }
            }
        }
        listen<TooltipEvent>(GsmMod.events) { event ->
            if (!ready) return@listen
            val price = store.price(SkyBlockItemUtil.metadata(event.stack).uuid) ?: return@listen
            event.lines.add(Component.literal("price paid: ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(formatCoins(price.toDouble())).withStyle(ChatFormatting.GOLD)))
        }
    }

    override fun onEnable() {
        ready = try {
            store.load()
            true
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read price paid data", error)
            false
        }
    }

    override fun onDisable() {
        pending = null
    }

    private fun record(uuid: String, price: Long) {
        if (!ready) return
        try {
            store.record(uuid, price)
        } catch (error: IOException) {
            logger.warn("Could not save price paid data", error)
            ClientFeedback.sendActionbar("could not save price paid")
        }
    }
}

internal object PricePaidLogic {
    const val ITEM_SLOT = 13
    private const val MATCH_WINDOW_MS = 120_000L
    private val purchased = Regex("""^You purchased (.+?) for ([\d,]+) coins!$""")
    private val claimed = Regex("""^You claimed (.+?) from (?:\[[^\]]+] )?\S+'s auction!$""")
    private const val AUCTION_ERROR = "There was an error with the auction house!"

    data class Viewed(val uuid: String, val name: String, val price: Long, val seenAt: Long)

    sealed interface Outcome {
        data class Bought(val name: String, val price: Long?) : Outcome
        data object Failed : Outcome
    }

    fun isAuctionView(title: String): Boolean {
        val clean = stripFormatting(title).trim()
        return clean == "BIN Auction View" || clean == "Auction View"
    }

    fun outcome(line: String): Outcome? {
        val clean = stripFormatting(line).trim()
        if (clean.startsWith(AUCTION_ERROR)) return Outcome.Failed
        purchased.matchEntire(clean)?.let { match ->
            return Outcome.Bought(match.groupValues[1].trim(), SkyBlockNumbers.parseGroupedLong(match.groupValues[2]))
        }
        claimed.matchEntire(clean)?.let { return Outcome.Bought(it.groupValues[1].trim(), null) }
        return null
    }

    fun matches(viewed: Viewed, bought: Outcome.Bought, now: Long): Boolean {
        if (now - viewed.seenAt > MATCH_WINDOW_MS) return false
        val sameName = bought.name.equals(viewed.name, ignoreCase = true) ||
            viewed.name.contains(bought.name, ignoreCase = true) || bought.name.contains(viewed.name, ignoreCase = true)
        return sameName || (bought.price != null && bought.price == viewed.price)
    }
}
