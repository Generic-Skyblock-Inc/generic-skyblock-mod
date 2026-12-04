package dev.gsm.features.crimson

import dev.gsm.core.config.ConfigMoves

internal fun ConfigMoves.Builder.crimsonMoves() {
    from("crimson_helpers", enabledByDefault = true) {
        feature("crimson_reputation")
        settings("crimson_reputation", "reputation_helper", "reputation_hud", "quest_waypoints", "hide_ready_quests",
            "daily_minibosses", "daily_kuudra", "npc_sack_hints")
        feature("ashfang")
        settings("ashfang", "ashfang_freeze", "ashfang_reset", "ashfang_hud", "ashfang_blazing_souls", "ashfang_gravity_orbs")
        toggleToFeature("rescue_route", default = true, to = "rescue_mission")
        settings("rescue_mission", "rescue_variant", "rescue_color")
        toggleToFeature("matriarch_helper", default = true, to = "matriarch")
        setting("pearl_color", to = "matriarch")
        toggleToFeature("sulphur_skitter_box", default = false, to = "sulphur_skitter")
        setting("skitter_color", to = "sulphur_skitter")
        feature("kuudra_profit")
        gatedToggle("vesuvius_solver", default = true, to = "kuudra_profit")
        gatedToggle("key_price_tooltip", default = true, to = "kuudra_profit")
        settings("kuudra_profit", "kuudra_pet_bonus", "lava_leech_bonus")
    }
    from("kuudra_chest_profit", enabledByDefault = true) {
        feature("kuudra_profit")
        gatedToggle("reward_chest_profit", default = true, to = "kuudra_profit")
    }
    from("kuudra_helpers", enabledByDefault = true) {
        feature("kuudra_pearls")
        settings("kuudra_pearls", "pearl_waypoints", "hide_far_pearls", "dynamic_pearls", "crate_priority", "safe_spots")
        feature("kuudra_alerts")
        settings("kuudra_alerts", "arrow_poison_warning", "arrow_poison_minimum", "danger_warning", "low_health_warning",
            "low_health_percent")
        toggleToFeature("kuudra_highlight", default = true, to = "kuudra_hitbox")
        setting("kuudra_color", to = "kuudra_hitbox")
    }
}
