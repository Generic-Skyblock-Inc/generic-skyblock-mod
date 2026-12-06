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
import dev.gsm.features.general.SackParser
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.TextColor

@GsmFeature
internal object FishingProfit : Feature(
    "fishing_profit", "Fishing Profit", "value of your fishing loot", Category.FISHING,
) {
    private val display = hud("profit", "Fishing Profit", HudBounds(x = 8f, y = 182f),
        listOf("Session: 12:36", "Drops: 7", "Loot value: 4.2M", "Coins/hr: 20M"))
    private val trackBaitCost = toggle("track_bait_cost", "Subtract Bait Cost", true)
    private val trackSackLoot = toggle("track_sack_loot", "Track Sack Loot", true)
    private val onlyWhenFishing = toggle("only_when_fishing", "Only Show While Fishing")
    private val drops = linkedMapOf<String?, Long>()
    private val baitUsed = linkedMapOf<String, Long>()
    private val recentDropTimes = mutableMapOf<String, Long>()
    private val activity = FishingActivity()
    internal fun tracksBaitCost(): Boolean = enabled && trackBaitCost.value

    init {
        FishingSessionState.ensureSubscribed()
        action("reset_session", "Reset Session", ::reset)
        FishingBait.onBaitConsumed = { name, amount ->
            if (enabled && trackBaitCost.value) {
                val id = name.uppercase().replace(' ', '_')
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
        listen<FishingCatch>(GsmMod.events) { activity.catch(it.creature, it.time) }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            val now = nowMs()
            if (trackSackLoot.value && FishingSessionState.isFishing(now) && SackParser.isSackMessage(event.plain)) {
                val hoverDrops = FishingProfitLogic.fromSackChanges(SackParser.chatChanges(event.formatted))
                val sackDrops = hoverDrops.ifEmpty { FishingProfitLogic.parseSackGain(event.plain) }
                if (sackDrops.isNotEmpty()) {
                    activity.markActive(now)
                    for ((id, count) in sackDrops) {
                        val lastAt = recentDropTimes[id]
                        if (lastAt == null || now - lastAt > DEDUPE_WINDOW_MS) {
                            drops[id] = (drops[id] ?: 0L) + count
                            recentDropTimes[id] = now
                        }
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
            drop.id?.let { recentDropTimes[it] = now }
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
        var baitCost = 0.0
        if (trackBaitCost.value) {
            for ((id, amount) in baitUsed) {
                val unit = prices.unitPrice(id) ?: continue
                baitCost += unit * amount
            }
        }
        val net = total - baitCost
        val hourlyRate = if (elapsed >= 1_000) formatCoins(net * 3_600_000 / elapsed) else null
        return profitLines(formatDuration(elapsed), count, unpriced, formatCoins(net), hourlyRate, baitCost)
    }

    private fun previewLines(): List<HudLine> = profitLines("12:36", 7, 0, "4.2M", "20M", 0.0)

    private fun profitLines(
        session: String, drops: Long, unpriced: Long, lootValue: String, hourlyRate: String?, baitCost: Double,
    ): List<HudLine> = buildList {
        val dropLine = HudText.line("Drops", "$drops")
        add(HudText.line("Session", session, HudText.AQUA))
        add(if (unpriced > 0) HudLine(dropLine.spans + HudSpan(" ($unpriced unpriced)", HudText.WARN)) else dropLine)
        add(HudText.line(if (baitCost > 0.0) "Net profit" else "Loot value", lootValue, HudText.COINS))
        if (baitCost > 0.0) add(HudText.line("Bait cost", "-${formatCoins(baitCost)}", HudText.BAD))
        add(if (hourlyRate == null) HudText.line("Coins/hr", "-", HudText.MUTED) else HudText.line("Coins/hr", hourlyRate, HudText.COINS))
    }

    private fun reset() {
        activity.reset()
        drops.clear()
        baitUsed.clear()
        recentDropTimes.clear()
    }

    private const val DEDUPE_WINDOW_MS = 3_000L
}

internal object FishingProfitLogic {
    private val sackItem = Regex("""\+(\d[\d,]*)\s+([A-Za-z][A-Za-z' -]+)""")

    fun fromSackChanges(changes: List<SackParser.Change>): List<Pair<String, Long>> = changes.mapNotNull { change ->
        if (change.delta <= 0L) return@mapNotNull null
        val id = SackParser.marketIds(change.name).firstOrNull()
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
