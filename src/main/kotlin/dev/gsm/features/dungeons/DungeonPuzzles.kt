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
import dev.gsm.features.dungeons.waterboard.WaterObjective
import dev.gsm.ui.hud.HudManager

@GsmFeature
internal object DungeonPuzzles : Feature(
    "dungeon_puzzles", "Puzzle Solvers", "solutions for dungeon puzzles", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    val water = group("Water Board") { toggle("water_board", "Water Board Solver", true) }
    val waterDynamic = group("Water Board") {
        toggle("water_dynamic", "Dynamic Replanning Solver", true).describedAs("simulates water live and replans after mistakes or lag")
    }
    val waterObjective = group("Water Board") {
        dropdown("water_objective", "Water Board Plan", WaterObjective.labels, WaterObjective.SAFEST.label, visibleWhen = { waterDynamic.value })
    }
    val waterReactionMs = group("Water Board") {
        slider("water_reaction_ms", "Reaction Time (ms)", 400.0, 150.0..1000.0, visibleWhen = { waterDynamic.value })
    }
    val waterClickSound = group("Water Board") {
        toggle("water_click_sound", "Click Sound", true, visibleWhen = { waterDynamic.value })
    }
    val waterShowSim = group("Water Board") {
        toggle("water_show_sim", "Show Simulated Water", visibleWhen = { waterDynamic.value })
    }
    val waterOptimized = group("Water Board") {
        toggle("water_optimized", "Optimized Solutions", visibleWhen = { !waterDynamic.value })
    }
    val waterTracer = group("Water Board") { toggle("water_tracer", "Next Lever Tracer", true) }
    val waterFirstColor = group("Water Board") { color("water_first_color", "Next Lever", 0x55FF55) }
    val waterSecondColor = group("Water Board") { color("water_second_color", "Lever After", 0xFFAA00) }
    val waterPath = group("Water Board") { toggle("water_path", "Water Path", true) }
    val waterPreview = group("Water Board") { toggle("water_preview", "Path After Next Lever", true) }
    val waterPathColor = group("Water Board") { color("water_path_color", "Water Path Color", 0x55AAFF) }
    val maze = group("Teleport Maze") { toggle("tp_maze", "Teleport Maze Solver", true) }
    val mazeTracer = group("Teleport Maze") { toggle("tp_maze_tracer", "Best Pad Tracer", true) }
    val mazeFilled = group("Teleport Maze") { toggle("tp_maze_filled", "Filled Pads", true) }
    val mazeOneColor = group("Teleport Maze") { color("tp_maze_one_color", "Only Pad", 0x55FF55) }
    val mazeManyColor = group("Teleport Maze") { color("tp_maze_many_color", "Possible Pads", 0xFFAA00) }
    val mazeVisitedColor = group("Teleport Maze") { color("tp_maze_visited_color", "Used Pads", 0xFF5555) }
    val mazeTracerColor = group("Teleport Maze") { color("tp_maze_tracer_color", "Tracer", 0x55FFFF) }
    val beams = group("Creeper Beams") { toggle("creeper_beams", "Creeper Beams Solver", true) }
    val beamLines = group("Creeper Beams") { toggle("creeper_beams_lines", "Lines Between Pairs") }
    val beamFilled = group("Creeper Beams") { toggle("creeper_beams_filled", "Filled Boxes", true) }
    val beamTracer = group("Creeper Beams") { toggle("beams_tracer", "Optimal Lantern Tracer") }
    val boulder = group("Boulder") { toggle("boulder", "Boulder Solver", true) }
    val boulderAll = group("Boulder") { toggle("boulder_all", "Show All Clicks") }
    val boulderFilled = group("Boulder") { toggle("boulder_filled", "Filled Boxes") }
    val boulderTracer = group("Boulder") { toggle("boulder_tracer", "Optimal Step Tracer") }
    val boulderColor = group("Boulder") { color("boulder_color", "Click", 0x55FF55) }
    val iceFill = group("Ice Fill") { toggle("ice_fill", "Ice Fill Solver", true) }
    val iceFillOptimized = group("Ice Fill") { toggle("ice_fill_optimized", "Optimized Patterns") }
    val iceFillColor = group("Ice Fill") { color("ice_fill_color", "Route", 0xFF55FF) }
    val blaze = group("Blaze") { toggle("blaze", "Blaze Solver", true) }
    val blazeOrder = group("Blaze") {
        dropdown("blaze_order", "Blaze Order", listOf("Auto", "Higher", "Lower"), "Auto")
    }
    val invertBlaze = group("Blaze") { toggle("blaze_invert", "Invert Order") }
    val blazeCount = group("Blaze") { slider("blaze_count", "Blazes Shown", 2.0, 1.0..10.0) }
    val blazeLine = group("Blaze") { toggle("blaze_line", "Line to Second Blaze", true) }
    val blazeLabel = group("Blaze") { toggle("blaze_label", "Next Label", true) }
    val blazeDoneParty = group("Blaze") { toggle("blaze_done_party", "Say Blaze Done in Party Chat") }
    val hideBlazesAfterSolve = group("Blaze") { toggle("hide_blazes_after_solve", "Hide Blazes After Solve") }
    val nextBlazeColor = group("Blaze") { color("next_color", "Next Blaze", 0x55FF55) }
    val secondBlazeColor = group("Blaze") { color("second_color", "Second Blaze and Line", 0xFFFF55) }
    val laterBlazeColor = group("Blaze") { color("other_color", "Later Blazes", 0xFFFFFF) }
    val ticTacToe = group("Tic Tac Toe") { toggle("tic_tac_toe", "Tic Tac Toe Solver", true) }
    val ticTacToeBlockWrong = group("Tic Tac Toe") {
        toggle("tic_tac_toe_block_wrong", "Block Wrong Buttons").describedAs("hold sneak to bypass")
    }
    val ticTacToeColor = group("Tic Tac Toe") { color("button_color", "Move", 0x55FF55) }
    val icePath = group("Ice Path") { toggle("ice_path", "Ice Path Solver", true) }
    val icePathColor = group("Ice Path") { color("ice_color", "Route", 0x55FFFF) }
    val weirdos = group("Three Weirdos") { toggle("three_weirdos", "Three Weirdos Solver") }
    val weirdosTitle = group("Three Weirdos") { toggle("weirdos_title", "Title") }
    val weirdosChest = group("Three Weirdos") { toggle("weirdos_chest", "Highlight Chest", true) }
    val weirdosColor = group("Three Weirdos") { color("weirdos_color", "Chest Color", 0x55FF55) }
    val quiz = group("Quiz") { toggle("quiz", "Quiz Solver") }
    val quizHighlight = group("Quiz") { toggle("quiz_highlight", "Highlight Answer", true) }
    val quizTimer = group("Quiz") { toggle("quiz_timer", "Quiz Timer", true) }
    val quizTimerHud = group("Quiz") {
        hud("quiz_timer_hud", "Quiz Timer", HudBounds(x = 0f, y = 72f, anchor = HudAnchor.TOP_CENTER), listOf("Quiz: 7.0s"))
    }
    val quizBlockWrong = group("Quiz") {
        toggle("quiz_block_wrong", "Block Wrong Answers").describedAs("hold sneak to bypass")
    }
    val quizColor = group("Quiz") { color("quiz_color", "Answer Color", 0x55FF55) }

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

    private fun clear() {
        RoomPuzzles.clear()
        WorldPuzzles.clear()
        NpcPuzzles.clear()
    }
}
