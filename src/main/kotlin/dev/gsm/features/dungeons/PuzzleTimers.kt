package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SkyBlockTextUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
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
    private val timers = toggle("puzzle_times", "puzzle solve times", true)
    private val draftPrompt = toggle("draft_prompt", "architects first draft prompt on fail", true)
    private val draftAnnounce = toggle("draft_announce", "announce draft use in party chat")
    private val puzzleHud = hud("puzzle_hud", "puzzle status", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT))
    private val showPlayers = toggle("show_players", "player names in hud", true).describedAs("who solved or failed each puzzle")

    init {
        action("reset_bests", "reset puzzle pbs") {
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
    private var rows = emptyList<PuzzleRow>()
    private var expectedPuzzles: Int? = null
    private var run = -1
    private var players = emptyMap<String, String>()
    private val previewPlayers = mapOf("Ice Path" to "Steve", "Boulder" to "Alex")
    private val hudPreview = PuzzleHudRows.build(
        listOf(PuzzleRow("Ice Path", PuzzleState.FAILED), PuzzleRow("Boulder", PuzzleState.SOLVED), PuzzleRow("Quiz", PuzzleState.PENDING)),
        expected = 4, startedAt = { 0L }, now = 23_000L,
    )

    init {
        listen<SkyBlockTextUpdateEvent>(GsmMod.events) { event ->
            syncRun()
            if (!event.tabChanged || inBoss()) return@listen
            val lines = GsmMod.skyBlock.tabLines
            rows = PuzzleTab.parse(lines)
            players = PuzzleTab.players(lines)
            expectedPuzzles = PuzzleTab.expectedCount(lines) ?: expectedPuzzles
            val solves = timer.observe(rows, nowMs())
            if (timers.value) solves.forEach(::recordSolve)
        }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || inBoss()) return@listen
            if (draftAnnounce.value) PuzzleFailChat.draftResetPuzzle(event.plain)?.let {
                ClientFeedback.sendPartyChat("used a draft to reset ${it.lowercase()}")
            }
            if (!draftPrompt.value) return@listen
            val failed = PuzzleFailChat.failedPlayer(event.plain) ?: return@listen
            val self = Minecraft.getInstance().player?.gameProfile?.name() ?: return@listen
            if (failed.equals(self, ignoreCase = true)) sendDraftPrompt()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerCustomHud(this, puzzleHud) { preview ->
            when {
                preview -> hudContent(hudPreview, previewPlayers)
                GsmMod.skyBlock.island != SkyBlockIsland.CATACOMBS || inBoss() -> null
                else -> PuzzleHudRows.build(rows, expectedPuzzles, timer::startedAt, nowMs())
                    .takeIf { it.isNotEmpty() }?.let { hudContent(it, players) }
            }
        }
    }

    override fun onDisable() = clear()

    private fun clear() {
        timer.clear()
        rows = emptyList()
        players = emptyMap()
        expectedPuzzles = null
    }

    private fun syncRun() {
        if (run == DungeonState.run) return
        run = DungeonState.run
        clear()
    }

    private fun hudContent(puzzles: List<PuzzleHudRow>, solvers: Map<String, String>): HudContent = HudContent(buildList {
        add(HudLine(listOf(HudSpan("§lpuzzles", HudText.AQUA))))
        for (puzzle in puzzles) {
            val (mark, color) = when (puzzle.state) {
                PuzzleState.SOLVED -> "✔" to HudText.GREEN
                PuzzleState.FAILED -> "✖" to HudText.RED
                PuzzleState.PENDING -> "✦" to PENDING_COLOR
            }
            val spans = mutableListOf(HudSpan("${puzzle.name} ", HudText.GRAY), HudSpan(mark, color))
            puzzle.elapsedMs?.let { spans += HudSpan(" ${it / 1000}s", HudText.YELLOW) }
            if (showPlayers.value && puzzle.state != PuzzleState.PENDING) {
                solvers[puzzle.name]?.let { spans += HudSpan(" $it", HudText.GRAY) }
            }
            add(HudLine(spans))
        }
    })

    private fun inBoss(): Boolean = DungeonState.progress?.bossEntered != false

    private const val PENDING_COLOR = 0xFFFFAA00.toInt()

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
