package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import dev.gsm.core.config.ConfigMoves.ListedToggle
import dev.gsm.features.dungeons.DeviceSolver
import dev.gsm.features.dungeons.DungeonPuzzles
import dev.gsm.features.dungeons.PuzzleLine
import dev.gsm.features.dungeons.PuzzleSolver

private const val PUZZLES = "dungeon_puzzles"
private const val DEVICES = "device_solvers"

private val puzzleSolvers = listOf(
    ListedToggle("water_board", true, PuzzleSolver.WATER_BOARD.label),
    ListedToggle("tp_maze", true, PuzzleSolver.TELEPORT_MAZE.label),
    ListedToggle("creeper_beams", true, PuzzleSolver.CREEPER_BEAMS.label),
    ListedToggle("boulder", true, PuzzleSolver.BOULDER.label),
    ListedToggle("ice_fill", true, PuzzleSolver.ICE_FILL.label),
    ListedToggle("blaze", true, PuzzleSolver.BLAZE.label),
    ListedToggle("tic_tac_toe", true, PuzzleSolver.TIC_TAC_TOE.label),
    ListedToggle("ice_path", true, PuzzleSolver.ICE_PATH.label),
    ListedToggle("three_weirdos", false, PuzzleSolver.THREE_WEIRDOS.label),
    ListedToggle("quiz", false, PuzzleSolver.QUIZ.label),
)

private val puzzleLines = listOf(
    ListedToggle("water_path", true, PuzzleLine.WATER_PATH.label),
    ListedToggle("water_preview", true, PuzzleLine.WATER_PREVIEW.label),
    ListedToggle("water_tracer", true, PuzzleLine.NEXT_LEVER.label),
    ListedToggle("tp_maze_tracer", true, PuzzleLine.BEST_PAD.label),
    ListedToggle("beams_tracer", false, PuzzleLine.NEXT_LANTERN.label),
    ListedToggle("creeper_beams_lines", false, PuzzleLine.BEAM_PAIRS.label),
    ListedToggle("boulder_tracer", false, PuzzleLine.NEXT_BOULDER.label),
    ListedToggle("blaze_line", true, PuzzleLine.SECOND_BLAZE.label),
    ListedToggle("blaze_label", true, PuzzleLine.NEXT_BLAZE_LABEL.label),
)

private val wrongClickBlocks = listOf(
    ListedToggle("tic_tac_toe_block_wrong", false, PuzzleSolver.TIC_TAC_TOE.label),
    ListedToggle("quiz_block_wrong", false, PuzzleSolver.QUIZ.label),
)

private val reversedBlazeOrders = mapOf("Higher" to "Lower", "Lower" to "Higher", "Auto" to DungeonPuzzles.AUTO_REVERSED)

private val sharedPuzzleSettings = mapOf(
    "do_now_color" to listOf(
        "water_first_color", "tp_maze_one_color", "boulder_color", "next_color", "button_color", "weirdos_color", "quiz_color",
        "ice_fill_color", "ice_color", "tp_maze_tracer_color",
    ),
    "do_next_color" to listOf("water_second_color", "tp_maze_many_color", "second_color"),
    "filled_boxes" to listOf("tp_maze_filled", "creeper_beams_filled", "boulder_filled"),
)

private val deviceSolvers = listOf(
    ListedToggle("simon_says", true, DeviceSolver.SIMON_SAYS.label),
    ListedToggle("arrow_align", true, DeviceSolver.ARROW_ALIGN.label),
    ListedToggle("arrows_device", true, DeviceSolver.ARROWS_DEVICE.label),
    ListedToggle("lights_on", true, DeviceSolver.LIGHTS_ON.label),
)

private val sharedDeviceColors = mapOf(
    "next_color" to listOf("simon_next_color", "arrows_first_aim_color"),
    "second_color" to listOf("simon_second_color", "arrows_second_aim_color"),
    "later_color" to listOf("simon_later_color", "arrows_third_aim_color"),
)

internal fun ConfigMoves.Builder.dungeonPuzzleMovesFrom0119() {
    fromLive(PUZZLES, enabledByDefault = true) {
        ownTogglesToList("solvers", *puzzleSolvers.toTypedArray())
        ownTogglesToList("lines", *puzzleLines.toTypedArray())
        ownTogglesToList("block_wrong", *wrongClickBlocks.toTypedArray())
        toggleIntoChoice("blaze_invert", default = false, key = "blaze_order", current = "Auto", swapped = reversedBlazeOrders)
        for ((shared, ids) in sharedPuzzleSettings) ids.forEach { setting(it, to = PUZZLES, renamed = shared) }
    }
    fromLive(DEVICES, enabledByDefault = true) {
        ownTogglesToList("solvers", *deviceSolvers.toTypedArray())
        for ((shared, ids) in sharedDeviceColors) ids.forEach { setting(it, to = DEVICES, renamed = shared) }
    }
}
