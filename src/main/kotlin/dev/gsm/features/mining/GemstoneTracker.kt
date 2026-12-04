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
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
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
        HudManager.registerLineHud(this, hud, "Gemstone money", preview = ::previewLines, lines = ::hudLines)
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

    private fun hudLines(): List<HudLine> {
        if (session.isEmpty) return emptyList()
        val tier = Tier.entries.first { it.label == sellAs.value }
        val prices = GsmMod.prices.currentSnapshot()
        val value = session.value(tier, prices::unitPrice)
        return buildList {
            add(HudText.line("made", formatCoins(value), HudText.COINS))
            add(rateLine(session.hourly(value)?.let(::formatCoins)))
            add(uptimeLine(formatDuration(session.uptimeMs), session.idle(nowMs())))
            if (session.pristineProcs > 0) {
                val pristine = session.pristineValue(tier, prices::unitPrice)
                add(pristineLine(formatCoins(pristine), session.hourly(pristine)?.let(::formatCoins), session.pristineProcs))
            }
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        HudText.line("made", "1.2M", HudText.COINS),
        rateLine("3.4M"),
        uptimeLine("21:15", paused = false),
        pristineLine("640K", "1.8M", 37),
    )

    private fun rateLine(rate: String?): HudLine =
        if (rate == null) HudText.line("per hour", "-", HudText.MUTED) else HudText.line("per hour", rate, HudText.COINS)

    private fun uptimeLine(uptime: String, paused: Boolean): HudLine = HudLine(buildList {
        addAll(HudText.line("uptime", uptime).spans)
        if (paused) add(HudSpan(" (paused)", HudText.WARN))
    })

    private fun pristineLine(value: String, hourly: String?, procs: Number): HudLine = HudLine(buildList {
        addAll(HudText.line("pristine", value, HudText.COINS).spans)
        hourly?.let { add(HudSpan(" ($it/h)", HudText.MUTED)) }
        add(HudSpan(", $procs procs", HudText.MUTED))
    })
}
