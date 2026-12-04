package dev.gsm.features.dungeons

import dev.gsm.core.config.ConfigMoves

internal fun ConfigMoves.Builder.dungeonPuzzleMoves() {
    from("room_puzzles", enabledByDefault = true) {
        feature("dungeon_puzzles")
        gatedToggle("water_board", default = true, to = "dungeon_puzzles")
        gatedToggle("tp_maze", default = true, to = "dungeon_puzzles")
        gatedToggle("creeper_beams", default = true, to = "dungeon_puzzles")
        gatedToggle("boulder", default = true, to = "dungeon_puzzles")
        gatedToggle("ice_fill", default = true, to = "dungeon_puzzles")
        settings(
            "dungeon_puzzles",
            "water_optimized", "water_tracer", "water_first_color", "water_second_color", "water_path", "water_preview",
            "water_path_color", "tp_maze_tracer", "tp_maze_filled", "tp_maze_one_color", "tp_maze_many_color",
            "tp_maze_visited_color", "tp_maze_tracer_color", "creeper_beams_lines", "creeper_beams_filled", "boulder_all",
            "boulder_filled", "boulder_color", "ice_fill_optimized", "ice_fill_color",
        )
    }
    from("world_puzzles", enabledByDefault = true) {
        feature("dungeon_puzzles")
        gatedToggle("blaze", default = true, to = "dungeon_puzzles")
        gatedToggle("tic_tac_toe", default = true, to = "dungeon_puzzles")
        gatedToggle("ice_path", default = true, to = "dungeon_puzzles")
        settings(
            "dungeon_puzzles",
            "blaze_order", "blaze_invert", "blaze_count", "blaze_line", "blaze_label", "blaze_done_party",
            "next_color", "second_color", "other_color", "button_color", "ice_color",
        )
    }
    from("puzzle_solvers", enabledByDefault = false) {
        feature("dungeon_puzzles")
        gatedToggle("three_weirdos", default = true, to = "dungeon_puzzles")
        gatedToggle("quiz", default = true, to = "dungeon_puzzles")
        settings("dungeon_puzzles", "weirdos_title", "weirdos_chest", "weirdos_color", "quiz_highlight", "quiz_color")
        toggleToFeature("experiments", default = true, to = "experiment_solvers")
    }
    from("wither_dragons", enabledByDefault = true) {
        feature("m7_dragons")
        settings(
            "m7_dragons",
            "dragon_hud", "priority_order", "split_dragons", "statue_waypoints", "ice_spray_alerts", "spawn_alert",
            "kill_times", "dragon_health", "arrow_hits", "dimensional_slash_alert",
        )
        feature("king_relics")
        settings("king_relics", "cauldron_waypoints", "relic_spawn_timer")
        setting("dragon_hud", to = "king_relics", renamed = "relic_hud")
    }
    from("terminal_progress_hud", enabledByDefault = false) {
        gatedToggle("custom_titles", default = false, to = "terminal_progress")
        gatedToggle("inactive_waypoints", default = true, to = "terminal_progress")
        gatedToggle("hide_hypixel_labels", default = false, to = "terminal_progress")
        settings(
            "terminal_progress",
            "terminal_progress", "own_titles_only", "replaced_kinds", "title_format", "waypoint_kinds", "waypoint_color",
        )
    }
    from("dungeon_boss", enabledByDefault = true) {
        setting("goldor_hud", to = "terminal_progress", renamed = "terminal_progress")
    }
}
