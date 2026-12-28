package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.GsmPaths
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SkyBlockTextUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudContent
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.formatSecondsHundredths
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import org.slf4j.LoggerFactory
import java.io.IOException

@GsmFeature
internal object PuzzleTimers : Feature(
    "puzzle_timers", "Puzzle Timers", "times puzzles and tracks pbs", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private val showHud = group("HUD") { toggle("show_hud", "Puzzle Status HUD", true) }
    private val puzzleHud = group("HUD") {
        hud("puzzle_hud", "Puzzle Status", HudBounds(x = -8f, y = 56f, anchor = HudAnchor.TOP_RIGHT), toggle = showHud)
    }
    private val showPlayers = group("HUD") {
        toggle("show_players", "Player Names in HUD", true, visibleWhen = { showHud.value })
            .describedAs("who solved or failed each puzzle")
    }
    private val timers = group("Chat & Draft") { toggle("puzzle_times", "Puzzle Solve Times", true) }
    private val draftPrompt = group("Chat & Draft") { toggle("draft_prompt", "Architects First Draft Prompt on Fail", true) }
    private val draftAnnounce = group("Chat & Draft") { toggle("draft_announce", "Announce Draft Use in Party Chat") }

    init {
        group("Chat & Draft") {
            action("reset_bests", "Reset Puzzle PBs") {
                if (!loadBests()) {
                    ClientFeedback.sendClientError("couldnt read puzzle pbs, nothing reset")
                    return@action
                }
                bests.clear()
                val saved = saveBests()
                if (saved) ClientFeedback.sendClientMessage("puzzle pbs reset") else ClientFeedback.sendClientError("couldnt save puzzle pbs")
            }
        }
    }

    private val logger = LoggerFactory.getLogger(PuzzleTimers::class.java)
    private val bests = PuzzleBestsStore { with(GsmPaths.default) { resolveFile(puzzlePbsFile) } }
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
            if (!event.tabChanged) return@listen
            observeTab(GsmMod.skyBlock.tabLines)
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

    override fun onEnable() {
        val skyBlock = GsmMod.skyBlock
        if (skyBlock.inSkyBlock && skyBlock.island == SkyBlockIsland.CATACOMBS) observeTab(skyBlock.tabLines)
    }

    override fun onDisable() = clear()

    private fun observeTab(lines: List<String>) {
        syncRun()
        if (inBoss()) return
        rows = PuzzleTab.parse(lines)
        players = PuzzleTab.players(lines)
        expectedPuzzles = PuzzleTab.expectedCount(lines) ?: expectedPuzzles
        val solves = timer.observe(rows, nowMs())
        if (timers.value) solves.forEach(::recordSolve)
    }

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
        add(HudText.title("Puzzles"))
        for (puzzle in puzzles) {
            val (mark, color) = when (puzzle.state) {
                PuzzleState.SOLVED -> "✔" to HudText.GOOD
                PuzzleState.FAILED -> "✖" to HudText.BAD
                PuzzleState.PENDING -> "✦" to HudText.WARN
            }
            val spans = mutableListOf(HudSpan("${puzzle.name} ", HudText.LABEL), HudSpan(mark, color))
            puzzle.elapsedMs?.let { spans += HudSpan(" ${it / 1000}s", HudText.VALUE) }
            if (showPlayers.value && puzzle.state != PuzzleState.PENDING) {
                solvers[puzzle.name]?.let { spans += HudSpan(" $it", DungeonState.classColor(it, HudText.MUTED)) }
            }
            add(HudLine(spans))
        }
    })

    private fun inBoss(): Boolean = DungeonState.progress?.bossEntered != false

    private fun recordSolve(solve: PuzzleSolve) {
        loadBests()
        val result = bests.record(solve)
        if (result.newBest) saveBests()
        val time = formatSecondsHundredths(solve.millis)
        val previous = result.previousBest
        val suffix = when {
            previous == null -> ", first pb"
            result.newBest -> ", new pb, was ${formatSecondsHundredths(previous)}"
            else -> ", pb ${formatSecondsHundredths(previous)}"
        }
        ClientFeedback.sendClientMessage("${solve.name.lowercase()} solved in $time$suffix")
    }

    private fun sendDraftPrompt() {
        ClientFeedback.sendClickable("puzzle failed, click to get an architects first draft", PuzzleFailChat.DRAFT_COMMAND)
    }

    private fun loadBests(): Boolean {
        val error = bests.load()
        if (error != null) {
            if (bests.readable) logger.warn("Puzzle PBs were corrupt, starting fresh", error)
            else logger.warn("Could not read puzzle PBs, not saving them until they load", error)
        }
        return bests.readable
    }

    private fun saveBests(): Boolean = try {
        bests.save()
    } catch (error: IOException) {
        logger.warn("could not save puzzle pbs", error)
        false
    }
}
