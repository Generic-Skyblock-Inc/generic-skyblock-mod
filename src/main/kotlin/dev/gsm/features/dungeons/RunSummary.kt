package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.run.RunSummaryParser
import dev.gsm.util.ClientFeedback

@GsmFeature
internal object RunSummary : Feature(
    "run_summary", "Run Summary", "compact end of run summary", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val runSummary = toggle("run_summary", "Compact Run Summary", true)
    private val hideHypixelSummary = toggle("hide_hypixel_summary", "Hide Hypixel Summary")

    private val summary = RunSummaryParser()
    private var run = -1

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar) onChat(event.plain)
        }
        listen<ChatReceiveCheck>(GsmMod.events) { check ->
            if (!check.message.actionbar && hideHypixelSummary.value && RunSummaryParser.isHypixelSummary(check.message.plain)) check.hide()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { summary.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { summary.clear() }
    }

    override fun onDisable() = summary.clear()

    private fun onChat(line: String) {
        if (run != DungeonState.run) {
            run = DungeonState.run
            summary.clear()
        }
        if (runSummary.value) summary.observe(line)?.let(ClientFeedback::sendClientMessage)
    }
}
