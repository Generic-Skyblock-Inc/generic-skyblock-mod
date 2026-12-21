package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.BlockInteractEvent
import dev.gsm.core.event.BlockUpdateEvent
import dev.gsm.core.event.ChatDecorateEvent
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.EntityInteractEvent
import dev.gsm.core.event.EntityRenderCheck
import dev.gsm.core.event.ServerTeleportEvent
import dev.gsm.core.event.ServerTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudManager

internal enum class PuzzleSolver(val label: String) {
    WATER_BOARD("Water Board"),
    TELEPORT_MAZE("Teleport Maze"),
    CREEPER_BEAMS("Creeper Beams"),
    BOULDER("Boulder"),
    ICE_FILL("Ice Fill"),
    BLAZE("Blaze"),
    TIC_TAC_TOE("Tic Tac Toe"),
    ICE_PATH("Ice Path"),
    THREE_WEIRDOS("Three Weirdos"),
    QUIZ("Quiz"),
}

internal enum class PuzzleLine(val label: String, val solver: PuzzleSolver, val shownByDefault: Boolean) {
    WATER_PATH("Water Path", PuzzleSolver.WATER_BOARD, true),
    WATER_PREVIEW("Water Preview", PuzzleSolver.WATER_BOARD, true),
    NEXT_LEVER("Next Lever", PuzzleSolver.WATER_BOARD, true),
    BEST_PAD("Best Pad", PuzzleSolver.TELEPORT_MAZE, true),
    NEXT_LANTERN("Next Lantern", PuzzleSolver.CREEPER_BEAMS, false),
    BEAM_PAIRS("Beam Pairs", PuzzleSolver.CREEPER_BEAMS, false),
    NEXT_BOULDER("Next Boulder", PuzzleSolver.BOULDER, false),
    SECOND_BLAZE("Second Blaze", PuzzleSolver.BLAZE, true),
    NEXT_BLAZE_LABEL("Next Blaze Label", PuzzleSolver.BLAZE, true),
}

@GsmFeature
internal object DungeonPuzzles : Feature(
    "dungeon_puzzles", "Puzzle Solvers", "solutions for dungeon puzzles", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    private val solvers = multiSelect(
        "solvers", "Solvers", PuzzleSolver.entries.map(PuzzleSolver::label),
        PuzzleSolver.entries.mapTo(LinkedHashSet(), PuzzleSolver::label),
    )
    private val lines = multiSelect(
        "lines", "Lines", PuzzleLine.entries.map(PuzzleLine::label),
        PuzzleLine.entries.filter(PuzzleLine::shownByDefault).mapTo(LinkedHashSet(), PuzzleLine::label),
        visibleWhen = { PuzzleLine.entries.any { solves(it.solver) } },
    )
    val filledBoxes = toggle(
        "filled_boxes", "Filled Boxes", true,
        visibleWhen = {
            solvesAny(
                PuzzleSolver.WATER_BOARD, PuzzleSolver.TELEPORT_MAZE, PuzzleSolver.CREEPER_BEAMS, PuzzleSolver.BOULDER,
                PuzzleSolver.BLAZE, PuzzleSolver.THREE_WEIRDOS, PuzzleSolver.QUIZ,
            )
        },
    )
    private val blockWrongClicks = multiSelect(
        "block_wrong", "Block Wrong Clicks", listOf(PuzzleSolver.TIC_TAC_TOE.label, PuzzleSolver.QUIZ.label),
        visibleWhen = { solvesAny(PuzzleSolver.TIC_TAC_TOE, PuzzleSolver.QUIZ) },
    ).describedAs("hold sneak to bypass")
    val waterDynamic = group("Water Board") {
        toggle("water_dynamic", "Dynamic Replanning Solver", true, visibleWhen = { solves(PuzzleSolver.WATER_BOARD) })
            .describedAs("simulates water live and replans after mistakes or lag")
    }
    val waterClickSound = group("Water Board") {
        toggle("water_click_sound", "Click Sound", true, visibleWhen = { solves(PuzzleSolver.WATER_BOARD) && waterDynamic.value })
    }
    val waterOptimized = group("Water Board") {
        toggle("water_optimized", "Optimized Solutions", visibleWhen = { solves(PuzzleSolver.WATER_BOARD) && !waterDynamic.value })
    }
    val boulderAll = group("Boulder") {
        toggle("boulder_all", "Show All Clicks", visibleWhen = { solves(PuzzleSolver.BOULDER) })
    }
    val iceFillOptimized = group("Ice Fill") {
        toggle("ice_fill_optimized", "Optimized Patterns", visibleWhen = { solves(PuzzleSolver.ICE_FILL) })
    }
    val blazeOrder = group("Blaze") {
        dropdown(
            "blaze_order", "Blaze Order", listOf("Auto", "Higher", "Lower", AUTO_REVERSED), "Auto",
            visibleWhen = { solves(PuzzleSolver.BLAZE) },
        )
    }
    val blazeCount = group("Blaze") {
        slider("blaze_count", "Blazes Shown", 2.0, 1.0..10.0, visibleWhen = { solves(PuzzleSolver.BLAZE) })
    }
    val blazeDoneParty = group("Blaze") {
        toggle("blaze_done_party", "Say Blaze Done in Party Chat", visibleWhen = { solves(PuzzleSolver.BLAZE) })
    }
    val hideBlazesAfterSolve = group("Blaze") {
        toggle("hide_blazes_after_solve", "Hide Blazes After Solve", visibleWhen = { solves(PuzzleSolver.BLAZE) })
    }
    val weirdosTitle = group("Three Weirdos") {
        toggle("weirdos_title", "Title", visibleWhen = { solves(PuzzleSolver.THREE_WEIRDOS) })
    }
    val weirdosChest = group("Three Weirdos") {
        toggle("weirdos_chest", "Highlight Chest", true, visibleWhen = { solves(PuzzleSolver.THREE_WEIRDOS) })
    }
    val quizHighlight = group("Quiz") {
        toggle("quiz_highlight", "Highlight Answer", true, visibleWhen = { solves(PuzzleSolver.QUIZ) })
    }
    val quizTimer = group("Quiz") {
        toggle("quiz_timer", "Quiz Timer", true, visibleWhen = { solves(PuzzleSolver.QUIZ) })
    }
    private val quizTimerHud = group("Quiz") {
        hud(
            "quiz_timer_hud", "Quiz Timer", HudBounds(x = 0f, y = 72f, anchor = HudAnchor.TOP_CENTER), listOf("Quiz: 7.0s"),
            visibleWhen = { solves(PuzzleSolver.QUIZ) && quizTimer.value },
        )
    }
    val doNowColor = group("Colors") {
        color("do_now_color", "Do Now Color", 0x55FF55, visibleWhen = { solvers.value.any { it != PuzzleSolver.CREEPER_BEAMS.label } })
    }
    val doNextColor = group("Colors") {
        color(
            "do_next_color", "Do Next Color", 0xFFAA00,
            visibleWhen = { solvesAny(PuzzleSolver.WATER_BOARD, PuzzleSolver.TELEPORT_MAZE, PuzzleSolver.BLAZE) },
        )
    }
    val otherColor = group("Colors") {
        color("other_color", "Other Color", 0xFFFFFF, visibleWhen = { solvesAny(PuzzleSolver.TELEPORT_MAZE, PuzzleSolver.BLAZE) })
    }
    val usedColor = group("Colors") {
        color("tp_maze_visited_color", "Used Color", 0xFF5555, visibleWhen = { solves(PuzzleSolver.TELEPORT_MAZE) })
    }
    val waterPathColor = group("Colors") {
        color(
            "water_path_color", "Water Path Color", 0x55AAFF,
            visibleWhen = { solves(PuzzleSolver.WATER_BOARD) && draws(PuzzleLine.WATER_PATH) },
        )
    }

    fun solves(solver: PuzzleSolver): Boolean = solver.label in solvers.value

    fun draws(line: PuzzleLine): Boolean = line.label in lines.value

    fun blocksWrongClicks(solver: PuzzleSolver): Boolean = solves(solver) && solver.label in blockWrongClicks.value

    private fun solvesAny(vararg candidates: PuzzleSolver): Boolean = candidates.any(::solves)

    init {
        action("reset", "Reset Solvers", RoomPuzzles::clear)
        listen<ClientTickEvent>(GsmMod.events, handler = RoomPuzzles::onTick)
        listen<ClientTickEvent>(GsmMod.events, handler = WorldPuzzles::onTick)
        listen<ClientTickEvent>(GsmMod.events, handler = NpcPuzzles::onTick)
        listen<ServerTickEvent>(GsmMod.events) {
            RoomPuzzles.onServerTick()
            NpcPuzzles.onServerTick()
        }
        listen<BlockUpdateEvent>(GsmMod.events, handler = RoomPuzzles::onBlockUpdate)
        listen<ServerTeleportEvent>(GsmMod.events, handler = RoomPuzzles::onServerTeleport)
        listen<EntityRenderCheck>(GsmMod.events, handler = WorldPuzzles::onEntityRender)
        listen<BlockInteractEvent>(GsmMod.events) { event ->
            WorldPuzzles.onBlockInteract(event)
            if (!event.cancelled) NpcPuzzles.onBlockInteract(event)
        }
        listen<EntityInteractEvent>(GsmMod.events, handler = NpcPuzzles::onEntityInteract)
        listen<ChatMessageEvent>(GsmMod.events, handler = NpcPuzzles::onChat)
        listen<ChatDecorateEvent>(GsmMod.events, handler = NpcPuzzles::onChatDecorate)
        listen<WorldRenderEvent>(GsmMod.events, handler = RoomPuzzles::render)
        listen<WorldRenderEvent>(GsmMod.events, handler = WorldPuzzles::render)
        listen<WorldRenderEvent>(GsmMod.events, handler = NpcPuzzles::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        RoomPuzzles.registerInputCallbacks()
        HudManager.registerLineHud(this, quizTimerHud, everyFrame = true, preview = NpcPuzzles::timerPreview, lines = NpcPuzzles::timerLines)
    }

    override fun onDisable() = clear()

    const val AUTO_REVERSED = "Auto Reversed"

    private fun clear() {
        RoomPuzzles.clear()
        WorldPuzzles.clear()
        NpcPuzzles.clear()
    }
}
