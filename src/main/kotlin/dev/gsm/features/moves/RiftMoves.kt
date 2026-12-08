package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves

internal fun ConfigMoves.Builder.riftMoves() {
    from("rift_helpers", enabledByDefault = false) {
        feature("enigma_souls")
        settings("enigma_souls", "enigma_souls", "show_found", "missing_color", "found_color", "soul_menu")
        feature("mirrorverse")
        settings("mirrorverse", "mirrorverse_waypoints", "dance_room", "dance_hud", "route_color", "crafting_room")
        feature("wyld_woods")
        settings("wyld_woods", "larva_highlight", "odonata_highlight", "shy_warning", "wyld_color")
        feature("rift_info")
        listOf("rift_timer", "rift_timer_max", "motes_display", "ubik_reminder").forEach { gatedToggle(it, default = true, to = "rift_info") }
        setting("rift_hud", to = "rift_info")
        feature("west_village")
        listOf("kloon_hacking", "vermin_counter", "gunther_race").forEach { gatedToggle(it, default = true, to = "west_village") }
        setting("race_color", to = "west_village")
        feature("dreadfarm")
        gatedToggle("agaricus_cap", default = true, to = "dreadfarm")
        feature("living_cave")
        gatedToggle("living_metal", default = true, to = "living_cave")
        feature("mountaintop")
        gatedToggle("timite_timer", default = true, to = "mountaintop")
        feature("stillgore_chateau")
        listOf("effigy_waypoints", "healing_alert", "mania_floor").forEach { gatedToggle(it, default = true, to = "stillgore_chateau") }
        settings("stillgore_chateau", "healing_threshold", "mania_hud")
        feature("colosseum")
        gatedToggle("blobbercyst", default = true, to = "colosseum")
    }
    from("rift_area_helpers", enabledByDefault = false) {
        feature("rift_info")
        listOf("motes_orbs", "punchcard", "crux_display", "crux_tooltip").forEach { gatedToggle(it, default = true, to = "rift_info") }
        settings("rift_info", "rift_area_hud", "rift_progress_hud")
        feature("west_village")
        gatedToggle("kloon_waypoints", default = true, to = "west_village")
        feature("dreadfarm")
        listOf("wilted_berberis", "volt_mood", "volt_lightning").forEach { gatedToggle(it, default = true, to = "dreadfarm") }
        feature("living_cave")
        gatedToggle("living_metal_suit", default = true, to = "living_cave")
        feature("mountaintop")
        gatedToggle("sun_gecko", default = true, to = "mountaintop")
        feature("stillgore_chateau")
        gatedToggle("splatter_hearts", default = true, to = "stillgore_chateau")
        feature("colosseum")
        listOf("kill_zone", "tentacle_hits").forEach { gatedToggle(it, default = true, to = "colosseum") }
    }
    from("end_helpers", enabledByDefault = false) {
        feature("dragon_fight")
        settings("dragon_fight", "dragon_info", "dragon_profit", "dragon_weight_chat", "superior_alert")
        feature("zealots_and_nodes")
        settings(
            "zealots_and_nodes", "ender_nodes", "node_color", "zealot_counter", "special_zealots", "special_color",
            "protector_tracker", "protector_waypoint", "end_hud",
        )
    }
}
