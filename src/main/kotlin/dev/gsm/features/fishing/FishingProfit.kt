package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.hud.SackParser
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.hourlyRate
import dev.gsm.util.nowMs
import dev.gsm.util.perHour
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.TextColor

@GsmFeature
internal object FishingProfit : Feature(
    "fishing_profit", "Fishing Profit", "value of your fishing loot", Category.FISHING,
) {
    private val display = group("HUD") {
        hud("profit", "Fishing Profit", HudBounds(x = 8f, y = 182f),
            listOf("Session: 12:36", "Drops: 7", "Loot value: 4.2M", "Coins/hr: 20M"))
    }
    private val onlyWhenFishing = group("HUD") { toggle("only_when_fishing", "Only Show While Fishing") }
    private val showCosts = group("HUD") { toggle("show_costs", "Show Costs Line") }
    private val showNetProfit = group("HUD") { toggle("show_net_profit", "Show Net Profit Line") }
    private val showCatches = group("HUD") { toggle("show_catches", "Show Catches Line") }
    private val trackBaitCost = group("Tracking") { toggle("track_bait_cost", "Subtract Bait Cost", true) }
    private val trackSackLoot = group("Tracking") { toggle("track_sack_loot", "Track Sack Loot", true) }
    private val drops = linkedMapOf<String?, Long>()
    private val baitUsed = linkedMapOf<String, Long>()
    private val consumablesUsed = linkedMapOf<String, Long>()
    private val chatDrops = ChatDropCredit()
    private var catchesCount = 0L
    private val activity = FishingActivity()
    internal fun tracksBaitCost(): Boolean = enabled && trackBaitCost.value

    init {
        FishingSessionState.ensureSubscribed()
        group("Tracking") {
            action("reset_session", "Reset Session", ::reset)
        }
        FishingBait.onBaitConsumed = { name, amount ->
            if (enabled && trackBaitCost.value) {
                val id = FishingProfitLogic.baitCostId(name)
                baitUsed[id] = (baitUsed[id] ?: 0L) + amount
            }
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        GsmMod.events.subscribe<WorldChangeEvent> { activity.leaveWorld() }
        listen<ClientTickEvent>(GsmMod.events) {
            val now = nowMs()
            if (it.client.player?.fishing != null) activity.markActive(now)
            activity.tick(now)
        }
        listen<FishingCatch>(GsmMod.events) {
            catchesCount += it.quantity
            activity.catch(it.creature, it.time)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            val now = nowMs()
            if (trackBaitCost.value || showCosts.value || showNetProfit.value) {
                FishingProfitLogic.consumableCostId(event.plain)?.let { id ->
                    consumablesUsed[id] = (consumablesUsed[id] ?: 0L) + 1L
                    activity.markActive(now)
                    return@listen
                }
            }
            if (trackSackLoot.value && FishingSessionState.isFishing(now) && SackParser.isSackMessage(event.plain)) {
                val hoverDrops = FishingProfitLogic.fromSackChanges(SackParser.chatChanges(event.formatted))
                val sackDrops = hoverDrops.ifEmpty { FishingProfitLogic.parseSackGain(event.plain) }
                if (sackDrops.isNotEmpty()) {
                    activity.markActive(now)
                    for ((id, count) in sackDrops) {
                        val fresh = chatDrops.consume(id, count, now)
                        if (fresh > 0L) drops[id] = (drops[id] ?: 0L) + fresh
                    }
                    return@listen
                }
            }
            val pet = FishingParsers.petName(event.plain)
            val rarity = pet?.let { fishingPetRarity(event.formatted, it) }
            val drop = FishingParsers.attributedDrop(event.plain, rarity) { sources ->
                activity.hasCatch(sources, now)
            } ?: return@listen
            activity.markActive(now)
            drop.id?.let { chatDrops.add(it, drop.count.toLong(), now) }
            drops[drop.id] = (drops[drop.id] ?: 0) + drop.count
        }
        HudManager.registerLineHud(this, display, preview = ::previewLines, lines = ::lines)
    }

    override fun onDisable() = reset()

    private fun lines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock || drops.isEmpty()) return emptyList()
        if (onlyWhenFishing.value && !FishingSessionState.isFishing()) return emptyList()
        val elapsed = activity.elapsed
        var unpriced = 0L
        var total = (drops["COINS"] ?: 0).toDouble()
        var count = 0L
        val prices = GsmMod.prices.snapshot
        for ((id, amount) in drops) {
            if (id == "COINS") continue
            count += amount
            val price = if (id == null) null else prices.unitPrice(id) ?: FishingParsers.npcSellPrice(id)
            if (price == null) unpriced += amount else total += price * amount
        }
        val costsCoins = FishingProfitLogic.totalCost(
            baitUsed = baitUsed,
            consumablesUsed = consumablesUsed,
            includeBait = trackBaitCost.value,
            includeConsumables = trackBaitCost.value || showCosts.value || showNetProfit.value,
            unitPrice = { id -> prices.bazaar[id]?.buyPrice?.takeIf { it > 0.0 && it.isFinite() } ?: prices.lowestBinQuote(id) },
        )
        val net = total - costsCoins
        val netPerHour = hourlyRate(net, elapsed)?.let(::formatCoins)
        val catchesPerHour = if (catchesCount > 0) perHour(catchesCount, elapsed) else null
        return FishingProfitLogic.hudLines(
            session = formatDuration(elapsed),
            drops = count,
            unpriced = unpriced,
            grossCoins = total,
            costsCoins = costsCoins,
            hourlyRate = netPerHour,
            catches = catchesCount,
            catchesPerHour = catchesPerHour,
            showCosts = showCosts.value,
            showNetProfit = showNetProfit.value,
            showCatches = showCatches.value,
        )
    }

    private fun previewLines(): List<HudLine> = FishingProfitLogic.hudLines(
        session = "12:36",
        drops = 7,
        unpriced = 0,
        grossCoins = 4_200_000.0,
        costsCoins = if (showCosts.value || showNetProfit.value) 200_000.0 else 0.0,
        hourlyRate = "20M",
        catches = 42,
        catchesPerHour = 200,
        showCosts = showCosts.value,
        showNetProfit = showNetProfit.value,
        showCatches = showCatches.value,
    )

    private fun reset() {
        activity.reset()
        drops.clear()
        baitUsed.clear()
        consumablesUsed.clear()
        chatDrops.clear()
        catchesCount = 0L
    }
}

internal object FishingProfitLogic {
    private val sackItem = Regex("""\+(\d[\d,]*)\s+([A-Za-z][A-Za-z' -]+)""")
    private val spaces = Regex("""\s+""")
    private const val MOBY_DUCK_ITEM_ID = "MOBY_DUCK_COLLECTOR_EDITION"
    private val modernBaitIds = mapOf(
        "Basic Bait" to "MINNOW_BAIT",
        "Epic Bait" to "DARK_BAIT",
        "Legendary Bait" to "LIGHT_BAIT",
    )

    fun baitCostId(name: String): String {
        val clean = cleanFishingText(name)
        modernBaitIds[clean]?.let { return it }
        if (clean.startsWith("Obfuscated-")) {
            return clean.replace("Obfuscated-", "OBFUSCATED_FISH_").replace(spaces, "_").uppercase()
        }
        return clean.replace("'", "").replace(spaces, "_").uppercase()
    }

    fun consumableCostId(raw: String): String? =
        if (cleanFishingText(raw) == ConsumableExpiryWatch.CONSUMED_MESSAGE) MOBY_DUCK_ITEM_ID else null

    fun totalCost(
        baitUsed: Map<String, Long>,
        consumablesUsed: Map<String, Long>,
        includeBait: Boolean,
        includeConsumables: Boolean,
        unitPrice: (String) -> Double?,
    ): Double {
        var total = 0.0
        if (includeBait) {
            for ((id, amount) in baitUsed) {
                val unit = unitPrice(id) ?: continue
                total += unit * amount
            }
        }
        if (includeConsumables) {
            for ((id, amount) in consumablesUsed) {
                val unit = unitPrice(id) ?: continue
                total += unit * amount
            }
        }
        return total
    }

    fun hudLines(
        session: String,
        drops: Long,
        unpriced: Long,
        grossCoins: Double,
        costsCoins: Double,
        hourlyRate: String?,
        catches: Long = 0L,
        catchesPerHour: Long? = null,
        showCosts: Boolean = false,
        showNetProfit: Boolean = false,
        showCatches: Boolean = false,
    ): List<HudLine> = buildList {
        val netCoins = grossCoins - costsCoins
        val dropLine = HudText.line("Drops", "$drops")
        add(HudText.line("Session", session, HudText.AQUA))
        add(if (unpriced > 0) HudLine(dropLine.spans + HudSpan(" ($unpriced unpriced)", HudText.WARN)) else dropLine)
        if (showCatches) {
            val rate = catchesPerHour?.let { " ($it/hr)" }.orEmpty()
            add(HudText.line("Catches", "$catches$rate", HudText.AQUA))
        }
        val extended = showCosts || showNetProfit
        if (!extended) {
            add(HudText.line(if (costsCoins > 0.0) "Net profit" else "Loot value", formatCoins(netCoins), HudText.COINS))
            if (costsCoins > 0.0) add(HudText.line("Bait cost", "-${formatCoins(costsCoins)}", HudText.BAD))
        } else {
            if (showCosts) {
                val costText = if (costsCoins > 0.0) "-${formatCoins(costsCoins)}" else "0"
                add(HudText.line("Costs", costText, if (costsCoins > 0.0) HudText.BAD else HudText.MUTED))
            }
            if (showNetProfit) {
                add(HudText.line("Net profit", formatCoins(netCoins), if (netCoins < 0.0) HudText.BAD else HudText.COINS))
            } else {
                add(HudText.line("Loot value", formatCoins(grossCoins), HudText.COINS))
            }
        }
        add(if (hourlyRate == null) HudText.line("Coins/hr", "-", HudText.MUTED) else HudText.line("Coins/hr", hourlyRate, HudText.COINS))
    }

    fun fromSackChanges(changes: List<SackParser.Change>): List<Pair<String, Long>> = changes.mapNotNull { change ->
        if (change.delta <= 0L) return@mapNotNull null
        val id = FishingParsers.knownItemId(change.name) ?: SackParser.marketIds(change.name).firstOrNull()
            ?: change.name.uppercase().replace(' ', '_').replace("'", "")
        id to change.delta
    }

    fun parseSackGain(raw: String): List<Pair<String, Long>> {
        val clean = dev.gsm.util.stripFormatting(raw).trim()
        if (!clean.startsWith("[Sacks]")) return emptyList()
        return sackItem.findAll(clean).mapNotNull { match ->
            val count = match.groupValues[1].replace(",", "").toLongOrNull()?.takeIf { it > 0L } ?: return@mapNotNull null
            val name = match.groupValues[2].trim()
            if (name.equals("items", ignoreCase = true) || name.equals("item", ignoreCase = true)) return@mapNotNull null
            val id = name.uppercase().replace(' ', '_').replace("'", "")
            id to count
        }.toList()
    }
}

internal class ChatDropCredit(private val windowMs: Long = SACK_REPORT_WINDOW_MS) {
    private class Credit(var amount: Long, val at: Long)

    private val credits = mutableMapOf<String, ArrayDeque<Credit>>()

    fun add(id: String, amount: Long, now: Long) {
        if (amount > 0L) credits.getOrPut(id, ::ArrayDeque).addLast(Credit(amount, now))
    }

    fun consume(id: String, amount: Long, now: Long): Long {
        val queue = credits[id] ?: return amount
        var remaining = amount
        while (remaining > 0L) {
            val credit = queue.firstOrNull() ?: break
            if (now - credit.at > windowMs) {
                queue.removeFirst()
                continue
            }
            val used = minOf(credit.amount, remaining)
            credit.amount -= used
            remaining -= used
            if (credit.amount == 0L) queue.removeFirst()
        }
        if (queue.isEmpty()) credits.remove(id)
        return remaining
    }

    fun clear() = credits.clear()

    companion object {
        const val SACK_REPORT_WINDOW_MS = 40_000L
    }
}

internal fun fishingPetRarity(message: Component, petName: String): String? {
    val parts = message.toFlatList()
    val part = parts.firstOrNull { it.string.trim() == petName }
        ?: parts.lastOrNull { it.string.substringBefore(" (+").trimEnd(' ', '!').endsWith(petName) }
        ?: return null
    val color = part.style.color ?: return null
    return when (color.value) {
        TextColor.fromLegacyFormat(ChatFormatting.LIGHT_PURPLE)?.value -> "MYTHIC"
        TextColor.fromLegacyFormat(ChatFormatting.GOLD)?.value -> "LEGENDARY"
        TextColor.fromLegacyFormat(ChatFormatting.DARK_PURPLE)?.value -> "EPIC"
        TextColor.fromLegacyFormat(ChatFormatting.BLUE)?.value -> "RARE"
        TextColor.fromLegacyFormat(ChatFormatting.GREEN)?.value -> "UNCOMMON"
        TextColor.fromLegacyFormat(ChatFormatting.WHITE)?.value -> "COMMON"
        else -> null
    }
}

internal class FishingActivity {
    private val recentCatches = mutableMapOf<String, Long>()
    private var activeUntil: Long? = null
    private var sampledAt: Long? = null
    var elapsed = 0L
        private set

    fun catch(creature: String, now: Long) {
        recentCatches[creature] = now
        markActive(now)
    }

    fun hasCatch(sources: Set<String>, now: Long): Boolean =
        sources.any { recentCatches[it]?.let { time -> now - time in 0..BarnTimer.lifetime } == true }

    fun markActive(now: Long) {
        tick(now)
        activeUntil = now + 15_000
    }

    fun tick(now: Long) {
        val until = activeUntil
        val previous = sampledAt
        if (previous != null && until != null) elapsed += (minOf(now, until) - previous).coerceAtLeast(0)
        sampledAt = now
    }

    fun leaveWorld() {
        recentCatches.clear()
        activeUntil = null
        sampledAt = null
    }

    fun reset() {
        leaveWorld()
        elapsed = 0L
    }
}
