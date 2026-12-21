package dev.gsm.features.dungeons.tracker

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import dev.gsm.GsmMod
import dev.gsm.command.GsmCommand
import dev.gsm.command.literal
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
import dev.gsm.core.repo.NeuConstants
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.dungeons.ChestProfit
import dev.gsm.features.dungeons.ChestProfitCalculator
import dev.gsm.features.dungeons.CroesusLogic
import dev.gsm.features.dungeons.DungeonBoardRevision
import dev.gsm.features.dungeons.DungeonFloor
import dev.gsm.features.dungeons.DungeonState
import dev.gsm.features.dungeons.RewardChestReader
import dev.gsm.features.dungeons.tracker.DungeonRngMeter.FloorReading
import dev.gsm.features.dungeons.tracker.RunTrackerLogic.ChestTarget
import dev.gsm.features.dungeons.tracker.RunTrackerLogic.Entry
import dev.gsm.features.dungeons.tracker.RunTrackerLogic.Options
import dev.gsm.features.dungeons.tracker.RunTrackerLogic.Totals
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ShortTimeUnit
import dev.gsm.util.chestSlots
import dev.gsm.util.formatCoins
import dev.gsm.util.formatDuration
import dev.gsm.util.formatShortDurationToMinutes
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.Slot
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object DungeonRunTracker : Feature(
    "dungeon_run_tracker", "Dungeon Run Tracker", "profit per hour and a history of your runs", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS, SkyBlockIsland.DUNGEON_HUB),
) {
    internal class History(
        val entries: List<Entry>,
        val options: Options,
        val sessionStartedAt: Long,
        val price: (String) -> Double?,
        val revision: Int,
    )

    private class LiveRun(val dungeonRun: Int, val startedAt: Long)
    private class ViewedChest(val chest: RewardChestReader.Chest, var seenAt: Long)

    private const val SESSION = "Session"
    private const val TOTAL = "Total"
    private const val CLAIM_WINDOW_MS = 15_000L
    private const val MINUTE_MS = 60_000L

    private val showHud = group("HUD") { toggle("show_hud", "Run Tracker HUD", true) }
    private val display = group("HUD") {
        hud("tracker", "Dungeon Runs", HudBounds(x = -8f, y = 140f, anchor = HudAnchor.TOP_RIGHT), listOf(
            "runs: 12 avg 06:44", "profit: 48.2M", "per hour: 21.4M", "rng meter: 3.1M", "time: 1h 32m (11m downtime)",
        ), toggle = showHud)
    }
    private val scope = group("HUD") { dropdown("scope", "Show", listOf(SESSION, TOTAL), SESSION) }
    private val countDowntime = group("Tracking") {
        toggle("count_downtime", "Count Downtime", true)
            .describedAs("time between runs counts toward per hour")
    }
    private val downtimeLimit = group("Tracking") {
        stepper(
            "downtime_limit", "Longest Break", 10.0, 1.0..60.0, 1.0, visibleWhen = { countDowntime.value },
        ) { "${it.toInt()}m" }.describedAs("longer breaks arent counted")
    }
    private val countMeter = group("Tracking") {
        toggle("count_rng_meter", "Count RNG Meter", true)
            .describedAs("adds a share of your selected meter drop every s and s+ run")
    }

    private val logger = LoggerFactory.getLogger(DungeonRunTracker::class.java)
    private val store by lazy { RunTrackerStore(with(GsmPaths.default) { resolveFile(dungeonRunsFile) }) }
    private val requiredScores = NeuConstants.file("rngscore.json", DungeonRngMeter::requiredScores)

    private var data = RunTrackerData()
    private var loaded = false
    private var unsaved = false
    private var revision = 0
    private var sessionStartedAt = System.currentTimeMillis()
    private var entries: List<Entry>? = null
    private var entriesLimitMs = 0L

    private val recorder = RunRecorder()
    private var liveRun: LiveRun? = null
    private var croesusRun: CroesusLogic.RunIdentity? = null
    private var observedScreen: AbstractContainerScreen<*>? = null
    private var board = DungeonBoardRevision()
    private var viewed: ViewedChest? = null
    private var kismetsUsed = 0

    init {
        group("History") {
            action("open_history", "Run History", ::openHistory)
            action("reset_session", "Reset Session") { sessionStartedAt = System.currentTimeMillis() }
            action("clear_history", "Clear History") { update(data.copy(runs = emptyList())) }
        }
        listen<ChatMessageEvent>(GsmMod.events) { event -> if (!event.actionbar) onChat(event.plain) }
        listen<ClientTickEvent>(GsmMod.events) { event -> observe(event.client.gui.screen() as? AbstractContainerScreen<*>) }
        GsmMod.events.subscribe<WorldChangeEvent> { if (enabled) leaveWorld() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { if (enabled) leaveWorld() }
        HudManager.registerLineHud(this, display, "Dungeon Runs", preview = ::previewLines, lines = ::hudLines)
    }

    override fun onEnable() {
        if (!loaded) load()
        requiredScores.refreshIfDue()
    }

    override fun onDisable() {
        leaveWorld()
        save()
    }

    @GsmCommand
    internal fun command(): LiteralArgumentBuilder<FabricClientCommandSource> =
        literal("runs", "opens your dungeon run history").executes { context ->
            if (enabled) {
                context.source.client.schedule(::openHistory)
                1
            } else {
                context.source.sendError(ClientFeedback.chatError("turn on dungeon run tracker first"))
                0
            }
        }

    internal fun history(): History = History(currentEntries(), options(), sessionStartedAt, ChestProfit.rewardPrices(), revision)

    internal fun deleteRun(startedAt: Long) = update(data.copy(runs = data.runs.filter { it.startedAt != startedAt }))

    private fun openHistory() {
        val client = Minecraft.getInstance()
        client.gui.setScreen(RunHistoryScreen(client.gui.screen()))
    }

    private fun options() = Options(countDowntime.value, downtimeLimit.value.toLong() * MINUTE_MS, countMeter.value)

    private fun currentEntries(): List<Entry> {
        val limit = downtimeLimit.value.toLong() * MINUTE_MS
        entries?.takeIf { entriesLimitMs == limit }?.let { return it }
        return RunTrackerLogic.entries(data.runs, limit).also {
            entries = it
            entriesLimitMs = limit
        }
    }

    private fun load() {
        loaded = try {
            data = store.load()
            entries = null
            revision++
            true
        } catch (error: Exception) {
            if (error !is IOException && error !is IllegalArgumentException) throw error
            logger.warn("Could not read dungeon runs", error)
            false
        }
    }

    private fun update(next: RunTrackerData) {
        if (next == data) return
        data = next
        entries = null
        revision++
        unsaved = true
        save()
    }

    private fun save() {
        if (!loaded || !unsaved) return
        try {
            store.save(data)
            unsaved = false
        } catch (error: IOException) {
            logger.warn("Could not save dungeon runs", error)
        }
    }

    private fun onChat(line: String) {
        when (val parsed = RunChat.parse(line)) {
            is RunChat.Line.TeamScore -> scoreRun(parsed)
            is RunChat.Line.BossDefeated -> recorder.bossDefeated(parsed.seconds)
            RunChat.Line.ExtraStats -> recordRun()
            is RunChat.Line.ChestRewards -> claimChest(parsed.type)
            RunChat.Line.KismetUsed -> if (viewed != null) kismetsUsed++
            null -> DungeonRngMeter.chat(line)?.let(::applyMeter)
        }
    }

    private fun scoreRun(line: RunChat.Line.TeamScore) {
        val progress = DungeonState.progress ?: return
        val wallMs = DungeonState.realElapsedMs() ?: (progress.elapsedSeconds * 1000L)
        recorder.scored(DungeonState.run, progress.floor, System.currentTimeMillis(), wallMs, line.score, line.grade)
    }

    private fun recordRun() {
        val run = recorder.finish(data.meters::get) ?: return
        liveRun = LiveRun(DungeonState.run, run.startedAt)
        update(data.copy(runs = RunTrackerLogic.trimmed(data.runs + run)))
    }

    private fun observe(screen: AbstractContainerScreen<*>?) {
        if (screen == null) {
            observedScreen = null
            return
        }
        val title = screen.title.string
        CroesusLogic.runViewIdentity(title)?.let { croesusRun = it }
        val slots = screen.chestSlots()
        val chestType = RewardChestReader.chestType(title, slots)
        val meterMenu = chestType == null && (DungeonRngMeter.isOverview(title) || DungeonRngMeter.pageFloor(title) != null)
        if (chestType == null && !meterMenu) {
            observedScreen = null
            return
        }
        if (screen !== observedScreen) {
            observedScreen = screen
            board = DungeonBoardRevision()
        }
        val changed = board.update(slots)
        if (chestType == null) {
            if (changed) readMeter(DungeonRngMeter.pageFloor(title), slots)
        } else if (changed) {
            viewed = ViewedChest(RewardChestReader.read(chestType, slots), nowMs())
        } else {
            viewed?.seenAt = nowMs()
        }
    }

    private fun chestTarget(): ChestTarget? =
        if (GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS) {
            liveRun?.takeIf { it.dungeonRun == DungeonState.run }?.let { ChestTarget.Live(it.startedAt) }
        } else croesusRun?.let(ChestTarget::Croesus)

    private fun claimChest(type: String) {
        val seen = viewed?.takeIf { it.chest.type.uppercase() == type && nowMs() - it.seenAt <= CLAIM_WINDOW_MS }
        val kismets = kismetsUsed
        viewed = null
        kismetsUsed = 0
        if (seen == null) return
        val target = chestTarget() ?: return
        val price = ChestProfit.rewardPrices()
        val openCost = seen.chest.cost?.let { ChestProfitCalculator.total(emptyList(), it, price) }
        val kismetPrice = if (kismets == 0) 0.0 else ChestProfit.kismetPrice()
        val chest = TrackedChest(
            type = seen.chest.type,
            openedAt = System.currentTimeMillis(),
            cost = (openCost?.cost ?: 0.0) + kismets * (kismetPrice ?: 0.0),
            loot = seen.chest.rewards.map { reward ->
                val value = ChestProfitCalculator.value(reward, price)
                TrackedLoot(value.name, value.id, value.count, value.coins)
            },
            costEstimated = openCost == null || openCost.estimated || kismetPrice == null,
        )
        val usesKey = (seen.chest.cost?.keys ?: 0) > 0
        RunTrackerLogic.attach(data.runs, target, chest, usesKey)?.let { update(data.copy(runs = it)) }
    }

    private fun readMeter(pageFloor: DungeonFloor?, slots: List<Slot>) {
        val items = slots.filter { !it.item.isEmpty }.map { slot ->
            val item = SkyBlockItemUtil.metadata(slot.item)
            DungeonRngMeter.MenuItem(item.displayName, item.marketId, item.lore)
        }
        DungeonRngMeter.readings(pageFloor, items).forEach(::applyMeter)
    }

    private fun applyMeter(reading: FloorReading) {
        val meters = when (reading) {
            is FloorReading.Empty -> data.meters - reading.floor
            is FloorReading.Selected -> {
                val selection = DungeonRngMeter.select(reading.drop, requiredScores.value?.get(reading.floor)) ?: return
                data.meters + (reading.floor to selection)
            }
        }
        update(data.copy(meters = meters))
    }

    private fun leaveWorld() {
        recordRun()
        liveRun = null
        croesusRun = null
        observedScreen = null
        viewed = null
        kismetsUsed = 0
    }

    private fun hudLines(): List<HudLine> {
        if (!loaded) return emptyList()
        val session = scope.value == SESSION
        val shown = if (session) currentEntries().filter { it.run.endedAt >= sessionStartedAt } else currentEntries()
        if (shown.isEmpty()) return emptyList()
        val options = options()
        val totals = RunTrackerLogic.summarize(shown, options, sessionStartedAt.takeIf { session }, ChestProfit.rewardPrices())
        return buildList {
            add(runsLine(totals.runs, totals.averageRunMs?.let(::formatDuration)))
            add(profitLine(formatCoins(totals.profit), totals.estimated))
            add(rateLine(totals.perHour?.let(::formatCoins)))
            if (options.countMeter && totals.meterProfit > 0) add(meterLine(formatCoins(totals.meterProfit)))
            else if (options.countMeter && meterUnknown()) add(HudText.line("rng meter", "open the rng meter menu", HudText.MUTED))
            add(timeLine(totals))
            if (session && totals.unclaimed > 0) add(HudText.line("unclaimed", "${totals.unclaimed} runs", HudText.WARN))
        }
    }

    private fun meterUnknown(): Boolean {
        val floor = DungeonState.progress?.floor ?: return false
        return GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS && floor !in data.meters
    }

    private fun previewLines(): List<HudLine> = listOf(
        runsLine(12, "06:44"),
        profitLine("48.2M", estimated = false),
        rateLine("21.4M"),
        meterLine("3.1M"),
        timeLine("1h 32m", "11m"),
    )

    private fun runsLine(runs: Int, average: String?): HudLine = HudLine(buildList {
        addAll(HudText.line("runs", runs.toString()).spans)
        average?.let { add(HudSpan(" avg $it", HudText.MUTED)) }
    })

    private fun profitLine(profit: String, estimated: Boolean): HudLine = HudLine(buildList {
        addAll(HudText.line("profit", profit, HudText.COINS).spans)
        if (estimated) add(HudSpan(" est", HudText.MUTED))
    })

    private fun rateLine(rate: String?): HudLine =
        if (rate == null) HudText.line("per hour", "-", HudText.MUTED) else HudText.line("per hour", rate, HudText.COINS)

    private fun meterLine(value: String): HudLine = HudText.line("rng meter", value, HudText.COINS)

    private fun timeLine(totals: Totals): HudLine =
        timeLine(shortTime(totals.timeMs), totals.downtimeMs.takeIf { it > 0 }?.let(::shortTime))

    private fun timeLine(time: String, downtime: String?): HudLine = HudLine(buildList {
        addAll(HudText.line("time", time).spans)
        downtime?.let { add(HudSpan(" ($it downtime)", HudText.MUTED)) }
    })

    private fun shortTime(millis: Long): String = formatShortDurationToMinutes(millis, ShortTimeUnit.HOURS)
}
