package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland

@GsmFeature
internal object DungeonPuzzles : Feature(
    "dungeon_puzzles", "Puzzle Solvers", "solutions for dungeon puzzles", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
) {
    val water = group("Water Board") { toggle("water_board", "Water Board Solver", true) }
    val waterOptimized = group("Water Board") { toggle("water_optimized", "Optimized Solutions") }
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
    val boulder = group("Boulder") { toggle("boulder", "Boulder Solver", true) }
    val boulderAll = group("Boulder") { toggle("boulder_all", "Show All Clicks") }
    val boulderFilled = group("Boulder") { toggle("boulder_filled", "Filled Boxes") }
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
    val nextBlazeColor = group("Blaze") { color("next_color", "Next Blaze", 0x55FF55) }
    val secondBlazeColor = group("Blaze") { color("second_color", "Second Blaze and Line", 0xFFFF55) }
    val laterBlazeColor = group("Blaze") { color("other_color", "Later Blazes", 0xFFFFFF) }
    val ticTacToe = group("Tic Tac Toe") { toggle("tic_tac_toe", "Tic Tac Toe Solver", true) }
    val ticTacToeColor = group("Tic Tac Toe") { color("button_color", "Move", 0x55FF55) }
    val icePath = group("Ice Path") { toggle("ice_path", "Ice Path Solver", true) }
    val icePathColor = group("Ice Path") { color("ice_color", "Route", 0x55FFFF) }
    val weirdos = group("Three Weirdos") { toggle("three_weirdos", "Three Weirdos Solver") }
    val weirdosTitle = group("Three Weirdos") { toggle("weirdos_title", "Title") }
    val weirdosChest = group("Three Weirdos") { toggle("weirdos_chest", "Highlight Chest", true) }
    val weirdosColor = group("Three Weirdos") { color("weirdos_color", "Chest Color", 0x55FF55) }
    val quiz = group("Quiz") { toggle("quiz", "Quiz Solver") }
    val quizHighlight = group("Quiz") { toggle("quiz_highlight", "Highlight Answer", true) }
    val quizColor = group("Quiz") { color("quiz_color", "Answer Color", 0x55FF55) }

    init {
        action("reset", "Reset Solvers", RoomPuzzles::clear)
        listen<ClientTickEvent>(GsmMod.events, handler = RoomPuzzles::onTick)
        listen<ClientTickEvent>(GsmMod.events, handler = WorldPuzzles::onTick)
        listen<ClientTickEvent>(GsmMod.events, handler = NpcPuzzles::onTick)
        listen<ChatMessageEvent>(GsmMod.events, handler = NpcPuzzles::onChat)
        listen<WorldRenderEvent>(GsmMod.events, handler = RoomPuzzles::render)
        listen<WorldRenderEvent>(GsmMod.events, handler = WorldPuzzles::render)
        listen<WorldRenderEvent>(GsmMod.events, handler = NpcPuzzles::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        RoomPuzzles.registerInputCallbacks()
    }

    override fun onDisable() = clear()

    private fun clear() {
        RoomPuzzles.clear()
        WorldPuzzles.clear()
        NpcPuzzles.clear()
    }
}
