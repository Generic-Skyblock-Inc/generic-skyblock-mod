package dev.gsm.features.fishing

import dev.gsm.core.config.ConfigMoves

internal fun ConfigMoves.Builder.fishingMoves() {
    from("fishing_helpers", enabledByDefault = false) {
        feature("bobber_timer")
        settings("bobber_timer", "bobber_timer", "start_on_liquid", "bite_title", "bite_sound", "bobber_hud")
        feature("fishing_bait")
        settings("fishing_bait", "bait_display", "no_bait_warning", "bait_change_warning", "bait_hud")
        feature("golden_fish")
        settings(
            "golden_fish", "golden_fish_timer", "golden_fish_highlight", "goldfin_level", "golden_fish_spawn_alert",
            "throw_warning", "throw_warning_seconds", "golden_fish_hud",
        )
        feature("totem_of_corruption")
        settings(
            "totem_of_corruption", "totem_overlay", "totem_own_only", "totem_max_distance", "totem_range", "totem_color",
            "totem_warning_seconds", "totem_hide_particles", "totem_hud",
        )
        feature("geyser")
        settings("geyser", "geyser_box", "geyser_only_fishing", "geyser_color", "hide_geyser_particles")
        feature("fishing_cleanup")
        settings(
            "fishing_cleanup", "hide_others_bobbers", "hide_chum_buckets", "mute_banshee", "mute_jade_dragon",
            "mute_reindrake_gifts", "hide_tadgang_nametags",
        )
    }
    from("trophy_fish", enabledByDefault = false) {
        feature("trophy_fish_tracker")
        gatedToggle("profile_counts", default = true, to = "trophy_fish_tracker")
        settings(
            "trophy_fish_tracker", "discovery_alert", "compact_chat", "rarity_alerts", "hide_repeats", "tooltip_counts",
            "show_uncaught", "tracker",
        )
    }
    from("trophy_fish_session", enabledByDefault = true) {
        feature("trophy_fish_tracker")
        gatedToggle("session_tracker", default = true, to = "trophy_fish_tracker")
        settings("trophy_fish_tracker", "trophy_hud", "hide_empty_trophy_hud", "trophy_fish_popups")
    }
    from("skyblock_events", enabledByDefault = false) {
        setting("share_rare_sc_coords", to = "sea_creature_alert")
    }
    from("fishing_stats", enabledByDefault = false) {
        toggleToFeature("efficiency", default = true, to = "fishing_efficiency")
        setting("efficiency_hud", to = "fishing_efficiency")
        toggleToFeature("festival", default = true, to = "fishing_festival")
        settings("fishing_festival", "festival_summary", "festival_hud")
        toggleToFeature("personal_bests", default = true, to = "fishing_personal_bests")
    }
}
