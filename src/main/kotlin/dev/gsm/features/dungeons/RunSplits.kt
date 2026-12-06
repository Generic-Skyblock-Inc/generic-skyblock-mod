package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.SortedMapStore
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import kotlinx.serialization.builtins.serializer

@GsmFeature
internal object RunSplits : Feature(
    "run_splits", "Run Splits", "millisecond dungeon split timer with floor pbs", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS),
) {
    private val splitsHud = hud(
        "hud", "Run Splits", HudBounds(x = 8f, y = 160f),
        listOf("Blood open: 0:24.12 (-1.05s)", "Boss entry: 1:18.40 (+0.32s)", "Total: 2:45.10"),
    )
    private val showDeltas = toggle("show_deltas", "Show PB Deltas", true)
    private val chatSummary = toggle("chat_summary", "Send Split Summary in Chat", true)

    private val store by lazy {
        SortedMapStore(GsmPaths.default.resolveFile(GsmPaths.default.runSplitsPbsFile), "gsm-run-splits-", Long.serializer(), Map<String, Long>::isEmpty)
    }
    private val tracker = RunSplitsTracker()
    private var pbs: MutableMap<String, Long> = mutableMapOf()
    private var runPbSnapshot: Map<String, Long> = emptyMap()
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
        GsmMod.events.subscribe<WorldChangeEvent> { tracker.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { tracker.clear() }
        HudManager.registerLineHud(this, splitsHud, everyFrame = true, preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() = tracker.clear()

    private fun ensureLoaded() {
        if (loaded) return
        pbs = runCatching { store.load().toMutableMap() }.getOrDefault(mutableMapOf())
        loaded = true
    }

    private fun onChat(line: String) {
        if (run != DungeonState.run) {
            run = DungeonState.run
            tracker.clear()
        }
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
            val key = "${finished.floor.name}_${split.name}"
            val prev = pbs[key]
            if (prev == null || ms < prev) {
                pbs[key] = ms
                anyPb = true
            }
        }
        val totalKey = "${finished.floor.name}_TOTAL"
        val prevTotal = pbs[totalKey]
        val isNewTotal = prevTotal == null || finished.totalMs < prevTotal
        if (isNewTotal) {
            pbs[totalKey] = finished.totalMs
            anyPb = true
        }
        if (anyPb) runCatching { store.save(pbs) }
        if (chatSummary.value) {
            val totalText = RunSplitsLogic.formatMillis(finished.totalMs)
            val suffix = when {
                prevTotal == null -> ", first pb"
                isNewTotal -> ", new pb, was ${RunSplitsLogic.formatMillis(prevTotal)}"
                else -> ", pb ${RunSplitsLogic.formatMillis(prevTotal)}"
            }
            ClientFeedback.sendClientMessage("${finished.floor.name.lowercase()} run: $totalText$suffix")
        }
    }

    private fun hudLines(): List<HudLine> {
        val floor = tracker.floor ?: return emptyList()
        val startedAt = tracker.startedAtMs ?: return emptyList()
        ensureLoaded()
        val now = nowMs()
        val compare = if (tracker.finishedAtMs != null) runPbSnapshot else pbs
        return buildList {
            for ((split, ms) in tracker.recorded) {
                val pb = if (showDeltas.value) compare["${floor.name}_${split.name}"] else null
                add(splitLine(split.label, ms, pb))
            }
            val totalMs = ((tracker.finishedAtMs ?: now) - startedAt).coerceAtLeast(0L)
            val totalPb = if (showDeltas.value) compare["${floor.name}_TOTAL"] else null
            add(splitLine("Total", totalMs, totalPb, HudText.AQUA))
        }
    }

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

    private fun previewLines(): List<HudLine> = listOf(
        splitLine("Blood open", 24_120L, 25_170L),
        splitLine("Boss entry", 78_400L, 78_080L),
        splitLine("Total", 165_100L, null, HudText.AQUA),
    )
}

internal data class FinishedRunSplits(
    val floor: DungeonFloor,
    val splits: Map<DungeonSplit, Long>,
    val totalMs: Long,
)

internal class RunSplitsTracker {
    var floor: DungeonFloor? = null
        private set
    var startedAtMs: Long? = null
        private set
    var finishedAtMs: Long? = null
        private set
    private val times = linkedMapOf<DungeonSplit, Long>()
    val recorded: Map<DungeonSplit, Long> get() = times

    fun observe(currentFloor: DungeonFloor, line: String, nowMs: Long): FinishedRunSplits? {
        val message = DungeonBossParser.parse(line)
        if (message == DungeonBossMessage.RunStarting) {
            clear()
            floor = currentFloor
            startedAtMs = nowMs
            return null
        }
        val start = startedAtMs ?: return null
        if (finishedAtMs != null) return null
        if (message == DungeonBossMessage.RunCompleted) {
            finishedAtMs = nowMs
            return FinishedRunSplits(floor ?: currentFloor, times.toMap(), (nowMs - start).coerceAtLeast(0L))
        }
        if (DungeonBossParser.isDefeat(line)) {
            finishedAtMs = nowMs
            return null
        }
        val split = DungeonSplits.matchSplit(floor ?: currentFloor, line) ?: return null
        times.putIfAbsent(split, (nowMs - start).coerceAtLeast(0L))
        return null
    }

    fun clear() {
        floor = null
        startedAtMs = null
        finishedAtMs = null
        times.clear()
    }
}

internal object RunSplitsLogic {
    fun formatMillis(millis: Long): String {
        val clamped = millis.coerceAtLeast(0L)
        val totalSeconds = clamped / 1_000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        val hundredths = (clamped % 1_000L) / 10L
        return if (minutes > 0L) {
            "$minutes:${seconds.toString().padStart(2, '0')}.${hundredths.toString().padStart(2, '0')}"
        } else {
            "$seconds.${hundredths.toString().padStart(2, '0')}s"
        }
    }

    fun formatDelta(deltaMs: Long): String {
        val sign = if (deltaMs <= 0L) "-" else "+"
        val absMs = kotlin.math.abs(deltaMs)
        return "$sign${absMs / 1_000L}.${((absMs % 1_000L) / 10L).toString().padStart(2, '0')}s"
    }
}
