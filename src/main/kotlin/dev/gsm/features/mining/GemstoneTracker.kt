package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.general.SackParser
import dev.gsm.features.mining.GemstoneTrackerLogic.Tier
import dev.gsm.ui.hud.HudManager
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.nowMs
import net.minecraft.network.chat.HoverEvent

@GsmFeature
internal object GemstoneTracker : Feature(
    "gemstone_tracker", "Gemstone Money Tracker", "coins per hour from gemstones you mine", Category.MINING, glaciteIslands,
) {
    private val hud = hud("gemstone_hud", "Gemstone Money", HudBounds(x = 8f, y = 182f), listOf(
        "made: 1.2M",
        "per hour: 3.4M",
        "uptime: 21:15",
        "pristine: 640K (1.8M/h), 37 procs",
    ))
    private val sellAs = dropdown("sell_as", "Price As", Tier.entries.map(Tier::label), Tier.FINE.label)

    private val session = GemstoneTrackerLogic.Session()

    init {
        action("reset", "Reset Tracker") { session.reset() }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event) }
        GsmMod.events.subscribe<ServerDisconnectEvent> { session.reset() }
        HudManager.registerTextHud(this, hud, "Gemstone money", ::hudLines)
    }

    override fun onDisable() = session.reset()

    private fun onChat(event: ChatMessageEvent) {
        val now = nowMs()
        GemstoneTrackerLogic.pristine(event.plain)?.let { session.addPristine(it, now) }
        if (!SackParser.isSackMessage(event.plain)) return
        for (part in event.formatted.toFlatList()) {
            val hover = part.style.hoverEvent as? HoverEvent.ShowText ?: continue
            for (gain in GemstoneTrackerLogic.sackGains(SackParser.changes(hover.value().string))) session.add(gain, now)
        }
    }

    private fun hudLines(): List<String> {
        if (session.isEmpty) return emptyList()
        val tier = Tier.entries.first { it.label == sellAs.value }
        val prices = GsmMod.prices.currentSnapshot()
        val value = session.value(tier, prices::unitPrice)
        val rate = session.hourly(value)?.let(::formatCoins) ?: "-"
        val paused = if (session.idle(nowMs())) " (paused)" else ""
        return buildList {
            add("made: ${formatCoins(value)}")
            add("per hour: $rate")
            add("uptime: ${formatDuration(session.uptimeMs)}$paused")
            if (session.pristineProcs > 0) {
                val pristine = session.pristineValue(tier, prices::unitPrice)
                val pristineRate = session.hourly(pristine)?.let { " (${formatCoins(it)}/h)" }.orEmpty()
                add("pristine: ${formatCoins(pristine)}$pristineRate, ${session.pristineProcs} procs")
            }
        }
    }
}
