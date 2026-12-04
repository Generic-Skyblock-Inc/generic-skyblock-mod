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
    private val drops = linkedMapOf<String?, Long>()
    private val activity = FishingActivity()
    init {
        action("reset_session", "Reset Session", ::reset)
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
            val pet = FishingParsers.petName(event.plain)
            val rarity = pet?.let { fishingPetRarity(event.formatted, it) }
            val drop = FishingParsers.attributedDrop(event.plain, rarity) { sources ->
                activity.hasCatch(sources, now)
            } ?: return@listen
            activity.markActive(now)
            drops[drop.id] = (drops[drop.id] ?: 0) + drop.count
        }
        HudManager.registerLineHud(this, display, preview = ::previewLines, lines = ::lines)
    }

    override fun onDisable() = reset()

    private fun lines(): List<HudLine> {
        if (!GsmMod.skyBlock.inSkyBlock || drops.isEmpty()) return emptyList()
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
        val hourlyRate = if (elapsed >= 1_000) formatCoins(total * 3_600_000 / elapsed) else null
        return profitLines(formatDuration(elapsed), count, unpriced, formatCoins(total), hourlyRate)
    }

    private fun previewLines(): List<HudLine> = profitLines("12:36", 7, 0, "4.2M", "20M")

    private fun profitLines(session: String, drops: Long, unpriced: Long, lootValue: String, hourlyRate: String?): List<HudLine> {
        val dropLine = HudText.line("Drops", "$drops")
        return listOf(
            HudText.line("Session", session, HudText.AQUA),
            if (unpriced > 0) HudLine(dropLine.spans + HudSpan(" ($unpriced unpriced)", HudText.WARN)) else dropLine,
            HudText.line("Loot value", lootValue, HudText.COINS),
            if (hourlyRate == null) HudText.line("Coins/hr", "-", HudText.MUTED) else HudText.line("Coins/hr", hourlyRate, HudText.COINS),
        )
    }

    private fun reset() {
        activity.reset()
        drops.clear()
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
