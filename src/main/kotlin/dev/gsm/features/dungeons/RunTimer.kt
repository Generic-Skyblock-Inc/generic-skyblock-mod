package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.run.RunSummaryLines
import dev.gsm.features.dungeons.score.DungeonScore as ScoreHud
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.SortedMapStore
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import kotlinx.serialization.builtins.serializer
import net.minecraft.client.Minecraft
import net.minecraft.util.ARGB

internal enum class RunTimerLine(val label: String) {
    SPLITS("Splits"), IN_GAME_TIME("In Game Time"), LAG("Lag"), SOLO_300("Solo 300"), MILESTONE("Class Milestone"), ESSENCE("Essence"),
}

@GsmFeature
internal object RunTimer : Feature(
    "run_timer", "Run Timer", "run time, splits and floor pbs", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS),
) {
    private val timerHud = hud(
        "hud", "Run Timer", HudBounds(x = 8f, y = 160f),
        listOf("Blood open: 24.12s (-1.05s)", "Boss entry: 1:18.40 (+0.32s)", "Total: 2:45.10"),
    )
    private val extraLines = multiSelect(
        "lines", "Extra Lines", RunTimerLine.entries.map(RunTimerLine::label), setOf(RunTimerLine.SPLITS.label),
    )
    private val showDeltas = toggle("show_deltas", "Show PB Deltas", true)

    private val store by lazy {
        SortedMapStore(GsmPaths.default.resolveFile(GsmPaths.default.runSplitsPbsFile), "gsm-run-splits-", Long.serializer(), Map<String, Long>::isEmpty)
    }
    private val tracker = RunSplitsTracker()
    private val solo = SoloClearTimer()
    private val essence = RunEssence()
    private var milestone: ClassMilestone? = null
    private var pbs: MutableMap<String, Long> = mutableMapOf()
    private var runPbSnapshot: Map<String, Long> = emptyMap()
    private var finishedRunLine: String? = null
    private var loaded = false
    private var run = -1

    init {
        action("reset_pbs", "Reset Run Split PBs") {
            ensureLoaded()
            pbs.clear()
            runCatching { store.save(pbs) }
            ClientFeedback.sendClientMessage("run split pbs reset")
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) onChat(stripFormatting(event.plain).trim())
        }
        listen<ClientTickEvent>(GsmMod.events) { onTick() }
        GsmMod.events.subscribe<WorldChangeEvent> { clearRun() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clearRun() }
        HudManager.registerLineHud(this, timerHud, everyFrame = true, preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() = clearRun()

    internal fun finishedRunLine(): String? = finishedRunLine

    private fun shows(line: RunTimerLine): Boolean = line.label in extraLines.value

    private fun clearRun() {
        tracker.clear()
        solo.clear()
        essence.clear()
        milestone = null
        finishedRunLine = null
    }

    private fun syncRun() {
        if (run == DungeonState.run) return
        run = DungeonState.run
        clearRun()
    }

    private fun ensureLoaded() {
        if (loaded) return
        pbs = runCatching { store.load().toMutableMap() }.getOrDefault(mutableMapOf())
        loaded = true
    }

    private fun onTick() {
        syncRun()
        if (shows(RunTimerLine.SOLO_300)) {
            solo.observe(
                DungeonState.teammates.size == 1, ScoreHud.currentScore()?.total, DungeonState.realElapsedMs(),
                DungeonState.progress?.deaths ?: 0,
            )
        }
    }

    private fun onChat(line: String) {
        syncRun()
        ClassMilestoneParser.parse(line)?.let { milestone = it }
        Minecraft.getInstance().player?.let { essence.observe(line, it.gameProfile.name()) }
        val floor = DungeonState.progress?.floor ?: return
        ensureLoaded()
        val now = nowMs()
        val wasStarted = tracker.startedAtMs != null
        val finished = tracker.observe(floor, line, now)
        if (!wasStarted && tracker.startedAtMs != null) {
            runPbSnapshot = pbs.toMap()
        }
        if (finished == null) return
        if (runPbSnapshot.isEmpty()) runPbSnapshot = pbs.toMap()
        var anyPb = false
        for ((split, ms) in finished.splits) {
            val key = pbKey(finished.floor, split.name)
            val prev = pbs[key]
            if (prev == null || ms < prev) {
                pbs[key] = ms
                anyPb = true
            }
        }
        val totalKey = pbKey(finished.floor, TOTAL_KEY)
        val prevTotal = pbs[totalKey]
        val isNewTotal = prevTotal == null || finished.totalMs < prevTotal
        if (isNewTotal) {
            pbs[totalKey] = finished.totalMs
            anyPb = true
        }
        if (anyPb) runCatching { store.save(pbs) }
        finishedRunLine = RunSummaryLines.runTime(finished.floor, finished.totalMs, prevTotal)
    }

    private fun hudLines(): List<HudLine> {
        val realMs = DungeonState.realElapsedMs()?.takeIf { DungeonState.progress != null }
        val trackedMs = tracker.elapsedMs(nowMs())
        val totalMs = trackedMs ?: realMs ?: return emptyList()
        val floor = tracker.floor
        ensureLoaded()
        val compare = when {
            floor == null || !showDeltas.value -> emptyMap()
            tracker.finishedAtMs != null -> runPbSnapshot
            else -> pbs
        }
        return buildList {
            if (floor != null && shows(RunTimerLine.SPLITS)) {
                for ((split, ms) in tracker.recorded) add(splitLine(split.label, ms, compare[pbKey(floor, split.name)]))
            }
            add(splitLine(TOTAL_LABEL, totalMs, floor?.let { compare[pbKey(it, TOTAL_KEY)] }, HudText.AQUA))
            if (realMs != null) {
                val scoreboard = DungeonState.scoreboardSeconds
                if (shows(RunTimerLine.IN_GAME_TIME)) add(inGameLine(scoreboard))
                if (shows(RunTimerLine.LAG)) RunClock.lagMs(realMs, scoreboard)?.let { add(lagLine(it)) }
            }
            if (shows(RunTimerLine.SOLO_300)) solo.clearedAtMs?.let { add(soloLine(it, solo.deaths)) }
            if (shows(RunTimerLine.MILESTONE)) milestone?.let { add(milestoneLine(it)) }
            if (shows(RunTimerLine.ESSENCE)) {
                for ((type, amount) in essence.totals) add(essenceLine(type, amount))
                if (essence.bonusWitherFound > 0) add(bonusWitherLine(essence.bonusWitherFound))
            }
        }
    }

    private fun previewLines(): List<HudLine> = buildList {
        if (shows(RunTimerLine.SPLITS)) {
            add(splitLine("Blood open", 24_120L, 25_170L))
            add(splitLine("Boss entry", 78_400L, 78_080L))
        }
        add(splitLine(TOTAL_LABEL, 165_100L, null, HudText.AQUA))
        if (shows(RunTimerLine.IN_GAME_TIME)) add(inGameLine(161))
        if (shows(RunTimerLine.LAG)) add(lagLine(3_300L))
        if (shows(RunTimerLine.SOLO_300)) add(soloLine(158_400L))
        if (shows(RunTimerLine.MILESTONE)) add(milestoneLine(ClassMilestone(DungeonClass.MAGE, 3)))
        if (shows(RunTimerLine.ESSENCE)) {
            add(essenceLine("wither", 14))
            add(bonusWitherLine(2))
        }
    }

    private fun pbKey(floor: DungeonFloor, name: String): String = "${floor.name}_$name"

    private fun splitLine(label: String, millis: Long, pb: Long?, valueColor: Int = HudText.VALUE): HudLine {
        val spans = mutableListOf(
            HudSpan("$label: ", HudText.LABEL),
            HudSpan(RunSplitsLogic.formatMillis(millis), valueColor),
        )
        if (pb != null) {
            val delta = millis - pb
            val color = if (delta <= 0L) HudText.GOOD else HudText.BAD
            spans += HudSpan(" (${RunSplitsLogic.formatDelta(delta)})", color)
        }
        return HudLine(spans)
    }

    private fun inGameLine(seconds: Int): HudLine =
        HudText.line("In game", "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}")

    private fun lagLine(lagMs: Long): HudLine = HudText.line("Lag", RunClock.formatSeconds(lagMs), HudText.WARN)

    internal fun soloLine(clearedMs: Long, deaths: Int = 0): HudLine = HudLine(listOfNotNull(
        HudSpan("Solo 300: ", HudText.LABEL),
        HudSpan(RunClock.format(clearedMs), HudText.GOOD),
        HudSpan(if (deaths == 1) " (1 death)" else " ($deaths deaths)", HudText.BAD).takeIf { deaths > 0 },
    ))

    private fun milestoneLine(reached: ClassMilestone): HudLine {
        val dungeonClass = reached.dungeonClass
        val max = ClassMilestoneParser.MAX_MILESTONE
        return HudLine(listOf(
            HudSpan(dungeonClass.name.lowercase().replaceFirstChar(Char::uppercaseChar), ARGB.opaque(dungeonClass.color)),
            HudSpan(" milestone: ", HudText.LABEL),
            HudSpan("${reached.number}/$max", HudText.progressColor(reached.number, max)),
        ))
    }

    private fun essenceLine(type: String, amount: Int): HudLine =
        HudText.line("${type.replaceFirstChar(Char::uppercaseChar)} essence", amount.toString(), ESSENCE_COLOR)

    private fun bonusWitherLine(found: Int): HudLine = HudText.line("Bonus wither found", found.toString(), HudText.GOOD)

    private const val ESSENCE_COLOR = 0xFFFF55FF.toInt()
    private const val TOTAL_LABEL = "Total"
    private const val TOTAL_KEY = "TOTAL"
}
