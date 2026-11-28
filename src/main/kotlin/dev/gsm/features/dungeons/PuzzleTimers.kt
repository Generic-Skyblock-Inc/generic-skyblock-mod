package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SkyBlockTextUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.ClickEvent
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

internal object PuzzleTimers : Feature(
    "puzzle_timers", "Puzzle Timers", "times puzzles and tracks pbs", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val timers = toggle("puzzle_times", "Puzzle solve times", true)
    private val draftPrompt = toggle("draft_prompt", "Architect's First Draft prompt on fail", true)

    init {
        action("reset_bests", "Reset puzzle PBs") {
            if (!loadBests()) {
                ClientFeedback.sendClientMessage("Could not read puzzle PBs, nothing reset")
                return@action
            }
            bests.clear()
            saveBests()
            ClientFeedback.sendClientMessage("Puzzle PBs reset")
        }
    }

    private val logger = LoggerFactory.getLogger(PuzzleTimers::class.java)
    private val bestsPath: Path by lazy { FabricLoader.getInstance().configDir.resolve("gsm/puzzle-pbs.json") }
    private val bests by lazy { PuzzleBestsStore(bestsPath) }
    private val timer = PuzzleTimer()
    private var run = -1

    init {
        listen<SkyBlockTextUpdateEvent>(GsmMod.events) { event ->
            syncRun()
            if (!event.tabChanged || !timers.value || inBoss()) return@listen
            timer.observe(PuzzleTab.parse(GsmMod.skyBlock.tabLines), nowMs()).forEach(::recordSolve)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !draftPrompt.value || inBoss()) return@listen
            val failed = PuzzleFailChat.failedPlayer(event.plain) ?: return@listen
            val self = Minecraft.getInstance().player?.gameProfile?.name() ?: return@listen
            if (failed.equals(self, ignoreCase = true)) sendDraftPrompt()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { timer.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { timer.clear() }
    }

    override fun onDisable() = timer.clear()

    private fun syncRun() {
        if (run == DungeonState.run) return
        run = DungeonState.run
        timer.clear()
    }

    private fun inBoss(): Boolean = DungeonState.progress?.bossEntered != false

    private fun recordSolve(solve: PuzzleSolve) {
        loadBests()
        val result = bests.record(solve)
        if (result.newBest) saveBests()
        val time = formatTerminalSeconds(solve.millis)
        val previous = result.previousBest
        val suffix = when {
            previous == null -> "(first PB)"
            result.newBest -> "(new PB, was ${formatTerminalSeconds(previous)})"
            else -> "(PB ${formatTerminalSeconds(previous)})"
        }
        ClientFeedback.sendClientMessage("${solve.name} solved in $time $suffix")
    }

    private fun sendDraftPrompt() {
        val client = Minecraft.getInstance()
        client.execute {
            val message = Component.literal("GSM · ").withStyle(ChatFormatting.GRAY).append(
                Component.literal("Puzzle failed, click to get an Architect's First Draft").withStyle {
                    it.withColor(ChatFormatting.YELLOW)
                        .withClickEvent(ClickEvent.RunCommand(PuzzleFailChat.DRAFT_COMMAND))
                        .withHoverEvent(HoverEvent.ShowText(Component.literal(PuzzleFailChat.DRAFT_COMMAND)))
                },
            )
            client.player?.sendSystemMessage(message)
        }
    }

    private fun loadBests(): Boolean {
        val error = bests.load()
        if (error != null) {
            if (bests.readable) logger.warn("Puzzle PBs were corrupt, starting fresh", error)
            else logger.warn("Could not read puzzle PBs, not saving them until they load", error)
        }
        return bests.readable
    }

    private fun saveBests() {
        try {
            bests.save()
        } catch (error: IOException) {
            logger.warn("Could not save puzzle PBs", error)
        }
    }
}
