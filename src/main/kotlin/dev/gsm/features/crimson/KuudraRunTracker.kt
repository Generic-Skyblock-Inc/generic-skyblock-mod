package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.crimson.KuudraChestProfit.Chest
import dev.gsm.features.crimson.KuudraChestProfit.Cost
import dev.gsm.features.crimson.KuudraChestProfit.Key
import dev.gsm.features.crimson.KuudraChestProfit.Reward
import dev.gsm.features.crimson.KuudraRunChat.Line
import dev.gsm.features.crimson.KuudraRunStats.Totals
import dev.gsm.features.crimson.KuudraTracker.Phase
import dev.gsm.features.economy.EconomyValue
import dev.gsm.features.inventory.ProfileScoped
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ShortTimeUnit
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.formatShortDurationToMinutes
import dev.gsm.util.nowMs
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen

@GsmFeature
internal object KuudraRunTracker : Feature(
    "kuudra_tracker", "Kuudra Tracker", "run times and chest profit per hour", Category.CRIMSON,
    setOf(SkyBlockIsland.KUUDRA, SkyBlockIsland.CRIMSON_ISLE, SkyBlockIsland.DUNGEON_HUB),
) {
    private class Source(val run: Long, val tier: Key?)
    private class Viewed(val chest: Chest, val cost: Cost, val rewards: List<Reward>, val source: Source, val seenAt: Long)
    private class Shown(val history: KuudraHistory, val since: Long?, val lines: List<HudLine>)

    private const val SESSION = "Session"
    private const val TOTAL = "Total"
    private const val CLAIM_WINDOW_MS = 15_000L

    private val display = hud("tracker", "Kuudra Tracker", HudBounds(x = -8f, y = 150f, anchor = HudAnchor.TOP_RIGHT), listOf(
        "Runs: 12 avg 05:12", "Best: 04:21", "Profit: 48.2M", "Per run: 4.0M", "Per hour: 21.4M", "Time: 1h 32m (11m downtime)",
    ))
    private val scope = dropdown("scope", "Show", listOf(SESSION, TOTAL), SESSION)

    private val profiles = ProfileScoped.tracked("kuudra runs") { uuid, profile ->
        val path = GsmPaths.default.profileFile(uuid.toString(), profile, "kuudra-runs", "kuudra-runs")
        EconomyValue(path, KuudraHistory.serializer(), KuudraHistory())
    }
    private val recorder = KuudraRunRecorder()
    private var sessionStartedAt = System.currentTimeMillis()
    private var liveRun: Source? = null
    private var visit: Source? = null
    private var inVisit = false
    private var viewed: Viewed? = null
    private var pricedFor: Pair<EconomyValue<KuudraHistory>, Long>? = null
    private var shown: Shown? = null

    init {
        action("reset_session", "Reset Session") { sessionStartedAt = System.currentTimeMillis() }
        action("reset_totals", "Reset Totals") { update { KuudraHistory() } }
        KuudraRunState.onUpdate { phase ->
            if (enabled && phase.entered == Phase.SUPPLIES) recorder.started(tier(), System.currentTimeMillis())
        }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<ClientTickEvent>(GsmMod.events) { event ->
            observe(event.client.gui.screen() as? AbstractContainerScreen<*>)
            reprice()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { if (enabled) leaveWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { if (enabled) leaveWorld() }
        HudManager.registerLineHud(
            this, display, "Kuudra Runs", islands = setOf(SkyBlockIsland.KUUDRA, SkyBlockIsland.CRIMSON_ISLE),
            preview = ::previewLines, lines = ::hudLines,
        )
    }

    override fun onDisable() = leaveWorld()

    private fun tier(): Key? = KuudraTiers.fromArea(GsmMod.skyBlock.area)

    private fun onChat(line: String) {
        when (val parsed = KuudraRunChat.parse(line)) {
            is Line.Ended -> if (GsmMod.skyBlock.island == SkyBlockIsland.KUUDRA) {
                recorder.ended(parsed.completed, tier(), System.currentTimeMillis())?.let { run ->
                    liveRun = Source(run.endedAt, run.tier)
                    record(run)
                }
            }
            is Line.Time -> recorder.timed(parsed.ms)?.let(::record)
            is Line.Claimed -> claim(parsed.chest)
            Line.KismetUsed -> reroll()
            null -> Unit
        }
    }

    private fun record(run: KuudraRun) = update { KuudraRunStats.record(it, run) }

    private fun observe(screen: AbstractContainerScreen<*>?) {
        val title = screen?.title?.string
        val chest = title?.let(Chest::fromTitle)
        val menuTier = title?.let(VesuviusMenu::runTier)
        if (menuTier != null && !inVisit) visit = Source(System.currentTimeMillis(), menuTier)
        inVisit = menuTier != null || chest != null
        if (screen == null || chest == null) return
        val read = KuudraChestProfitOverlay.readRewardChest(chest, screen.chestSlots()) ?: return
        viewed = Viewed(chest, read.cost, read.rewards, source(read.cost), nowMs())
    }

    private fun source(cost: Cost): Source {
        if (GsmMod.skyBlock.island == SkyBlockIsland.KUUDRA) liveRun?.let { return it }
        return visit ?: Source(System.currentTimeMillis(), tier() ?: cost.key).also { visit = it }
    }

    private fun fresh(): Viewed? = viewed?.takeIf { nowMs() - it.seenAt <= CLAIM_WINDOW_MS }

    private fun claim(chest: Chest) {
        val seen = fresh()?.takeIf { it.chest == chest } ?: return
        viewed = null
        val claim = KuudraRunStats.claim(
            seen.source.run, seen.source.tier ?: seen.cost.key, chest, System.currentTimeMillis(),
            seen.rewards, seen.cost, KuudraChestProfitOverlay.essenceMultiplier, prices(),
        )
        update { KuudraRunStats.add(it, claim) }
    }

    private fun reroll() {
        val seen = fresh() ?: return
        val feather = KuudraRunStats.reroll(seen.source.run, seen.source.tier ?: seen.cost.key, seen.chest, System.currentTimeMillis(), prices())
        update { KuudraRunStats.add(it, feather) }
    }

    private fun prices(): KuudraPrices {
        val prices = GsmMod.prices.currentSnapshot()
        return KuudraPrices(prices::unitPrice, { KuudraChestProfitOverlay.buyPrice(prices, it) }, prices.bazaar.isNotEmpty())
    }

    private fun reprice() {
        val store = profiles.writable ?: return
        val mark = store to GsmMod.prices.snapshotVersion
        if (mark == pricedFor) return
        pricedFor = mark
        KuudraRunStats.repriced(store.current, prices())?.let(store::update)
    }

    private fun update(change: (KuudraHistory) -> KuudraHistory?) {
        val store = profiles.writable ?: return
        change(store.current)?.let(store::update)
    }

    private fun leaveWorld() {
        recorder.reset()
        liveRun = null
        visit = null
        inVisit = false
        viewed = null
    }

    private fun hudLines(): List<HudLine> {
        val history = profiles.current?.current ?: return emptyList()
        val since = sessionStartedAt.takeIf { scope.value == SESSION }
        shown?.takeIf { it.history === history && it.since == since }?.let { return it.lines }
        return lines(history, since).also { shown = Shown(history, since, it) }
    }

    private fun lines(history: KuudraHistory, since: Long?): List<HudLine> {
        val totals = KuudraRunStats.summarize(history, since)
        if (totals.runs == 0 && totals.claimed == 0) return emptyList()
        return buildList {
            add(runsLine(totals.completed, totals.averageMs?.let(::formatDuration), totals.failed))
            totals.bestMs?.let { add(HudText.line("Best", formatDuration(it))) }
            add(profitLine(formatCoins(totals.profit), totals.unpriced))
            totals.perRun?.let { add(HudText.line("Per run", formatCoins(it), HudText.COINS)) }
            add(rateLine(totals.perHour?.let(::formatCoins)))
            add(timeLine(totals))
            val tiers = KuudraRunStats.byTier(history, since)
            if (tiers.size > 1) for ((tier, split) in tiers) add(tierLine("T${tier.ordinal + 1}", split))
        }
    }

    private fun previewLines(): List<HudLine> = listOf(
        runsLine(12, "05:12", 0),
        HudText.line("Best", "04:21"),
        profitLine("48.2M", 0),
        HudText.line("Per run", "4.0M", HudText.COINS),
        rateLine("21.4M"),
        timeLine("1h 32m", "11m"),
    )

    private fun runsLine(completed: Int, average: String?, failed: Int): HudLine = HudLine(buildList {
        addAll(HudText.line("Runs", completed.toString()).spans)
        average?.let { add(HudSpan(" avg $it", HudText.MUTED)) }
        if (failed > 0) add(HudSpan(", $failed failed", HudText.MUTED))
    })

    private fun profitLine(profit: String, unpriced: Int): HudLine = HudLine(buildList {
        addAll(HudText.line("Profit", profit, HudText.COINS).spans)
        if (unpriced > 0) add(HudSpan(" ($unpriced unpriced)", HudText.WARN))
    })

    private fun rateLine(rate: String?): HudLine =
        if (rate == null) HudText.line("Per hour", "-", HudText.MUTED) else HudText.line("Per hour", rate, HudText.COINS)

    private fun timeLine(totals: Totals): HudLine =
        timeLine(shortTime(totals.timeMs), totals.downtimeMs.takeIf { it > 0 }?.let(::shortTime))

    private fun timeLine(time: String, downtime: String?): HudLine = HudLine(buildList {
        addAll(HudText.line("Time", time).spans)
        downtime?.let { add(HudSpan(" ($it downtime)", HudText.MUTED)) }
    })

    private fun tierLine(tier: String, totals: Totals): HudLine = HudLine(buildList {
        addAll(HudText.line(tier, "${totals.completed} runs").spans)
        totals.perRun?.let { add(HudSpan(", ${formatCoins(it)} per run", HudText.MUTED)) }
    })

    private fun shortTime(millis: Long): String = formatShortDurationToMinutes(millis, ShortTimeUnit.HOURS)
}
