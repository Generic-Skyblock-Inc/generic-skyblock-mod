package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.run.RunSummaryBlock
import dev.gsm.features.dungeons.run.RunSummaryParser
import dev.gsm.features.dungeons.run.RunSummaryPart
import dev.gsm.features.dungeons.run.SummaryLine
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs

@GsmFeature
internal object RunSummary : Feature(
    "run_summary", "Run Summary", "one chat block at the end of a run", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val parts = multiSelect(
        "parts", "Included Parts", RunSummaryPart.entries.map(RunSummaryPart::label),
        setOf(RunSummaryPart.SCORE.label, RunSummaryPart.RUN_TIME.label, RunSummaryPart.PLAYER_SECRETS.label),
    ).describedAs("run time, phase times, room splits and secrets need their own feature on")
    private val hideHypixelSummary = toggle("hide_hypixel_summary", "Hide Hypixel Summary")

    private val parser = RunSummaryParser()
    private val block = RunSummaryBlock(MAX_WAIT_MS)
    private var run = -1
    private var summarized = false

    init {
        listen<ChatMessageEvent>(GsmMod.events, priority = AFTER_OTHER_FEATURES) { event ->
            if (!event.actionbar) onChat(event.plain)
        }
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (!check.message.actionbar && hideHypixelSummary.value && RunSummaryParser.isHypixelSummary(check.message.plain)) check.hide()
        }
        listen<ClientTickEvent>(GsmMod.events) { print(block.takeWhenReady(nowMs())) }
        GsmMod.events.subscribe<WorldChangeEvent> {
            print(block.take())
            parser.clear()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    internal fun includes(part: RunSummaryPart): Boolean = enabled && part.label in parts.value

    internal fun secretsCounted(line: SummaryLine?) {
        if (includes(RunSummaryPart.PLAYER_SECRETS)) print(block.offer(RunSummaryPart.PLAYER_SECRETS, listOfNotNull(line)))
    }

    private fun clear() {
        parser.clear()
        block.clear()
    }

    private fun onChat(line: String) {
        if (run != DungeonState.run) {
            run = DungeonState.run
            summarized = false
            clear()
        }
        if (!summarized && DungeonBossParser.completesRun(line)) openBlock()
        val scoreLine = parser.observe(line) ?: return
        if (includes(RunSummaryPart.SCORE)) print(block.offer(RunSummaryPart.SCORE, listOf(SummaryLine(scoreLine))))
    }

    private fun openBlock() {
        summarized = true
        val awaited = buildSet {
            if (includes(RunSummaryPart.SCORE)) add(RunSummaryPart.SCORE)
            if (includes(RunSummaryPart.PLAYER_SECRETS) && PlayerSecrets.countingSecrets) add(RunSummaryPart.PLAYER_SECRETS)
        }
        block.open(nowMs(), awaited)
        offer(RunSummaryPart.RUN_TIME) { listOfNotNull(RunTimer.finishedRunLine()) }
        offer(RunSummaryPart.PHASE_TIMES) { listOfNotNull(DungeonBoss.phaseTimesLine()) }
        offer(RunSummaryPart.ROOM_SPLITS, RoomInfo::roomSplitLines)
    }

    private fun offer(part: RunSummaryPart, lines: () -> List<String>) {
        if (includes(part)) block.offer(part, lines().map { SummaryLine(it) })
    }

    private fun print(lines: List<SummaryLine>) {
        lines.forEach { ClientFeedback.sendClientMessage(it.text, it.names) }
    }

    private const val MAX_WAIT_MS = 10_000L
    private const val AFTER_OTHER_FEATURES = -100
}
