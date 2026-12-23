package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import dev.gsm.features.dungeons.PuzzleSolver
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

private val turnedOn = listOf(
    "terminal_solvers", "chest_profit",
    "commission_waypoints", "hotm_helper", "metal_detector", "fossil_solver", "crystal_hollows", "cold", "mineshaft",
    "experiment_solvers", "slot_lock",
    "rift_info", "dreadfarm", "living_cave", "mirrorverse", "mountaintop", "stillgore_chateau", "west_village", "wyld_woods",
    "colosseum",
    "dragon_fight",
    "museum_overlay", "anvil_helper", "minion_helper",
    "pests", "trapper_helpers", "jacob_contest_summary", "garden_menus", "composter_menu", "island_helpers",
    "golden_fish", "geyser",
)

private val solversBeforeWeirdosAndQuiz = PuzzleSolver.entries - PuzzleSolver.THREE_WEIRDOS - PuzzleSolver.QUIZ

internal fun ConfigMoves.Builder.defaultChanges() {
    turnedOn.forEach { changedDefault(1, it, "enabled", JsonPrimitive(false)) }
    changedDefault(1, "dungeon_puzzles", "solvers", JsonArray(solversBeforeWeirdosAndQuiz.map { JsonPrimitive(it.label) }))
    changedDefault(2, "deployables", "show_buffs", JsonPrimitive(true))
    changedDefault(3, "tactical_insertion", "tac_start_box", JsonPrimitive(false))
    changedDefault(4, "commission_waypoints", "show_commissions", JsonPrimitive(false))
    changedDefault(4, "trophy_fish_tracker", "only_when_fishing", JsonPrimitive(false))
    changedDefault(6, "item_badges", "menu_level", JsonPrimitive(false))
}
