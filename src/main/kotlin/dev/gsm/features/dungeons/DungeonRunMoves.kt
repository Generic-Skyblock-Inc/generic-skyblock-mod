package dev.gsm.features.dungeons

import dev.gsm.core.config.ConfigMoves

internal fun ConfigMoves.Builder.dungeonRunMoves() {
    from("dungeon_qol", enabledByDefault = false) {
        feature("blood_camp")
        settings("blood_camp", "watcher_timer", "watcher_alert", "watcher_hud", "blood_landing", "blood_landing_color")

        feature("dungeon_teammates")
        gatedToggle("class_boxes", default = false, to = "dungeon_teammates")
        gatedToggle("dupe_class_alert", default = true, to = "dungeon_teammates")
        gatedToggle("low_health_alert", default = false, to = "dungeon_teammates")
        gatedToggle("death_counter", default = false, to = "dungeon_teammates")
        gatedToggle("tank_range", default = false, to = "dungeon_teammates")
        gatedToggle("tank_protected_boxes", default = false, to = "dungeon_teammates")
        gatedToggle("start_confirm", default = true, to = "dungeon_teammates")
        settings("dungeon_teammates", "death_hud", "tank_range_color", "tank_range_hud")

        feature("room_info")
        settings(
            "room_info", "room_cleared_alert", "room_secrets_alert", "rare_room_alert", "room_splits", "room_time_hud",
            "room_info", "room_info_hud",
        )

        feature("run_summary")
        settings("run_summary", "run_summary", "hide_hypixel_summary")

        toggleToFeature("crypt_reminder", default = true, to = "crypt_reminder")
        settings("crypt_reminder", "crypt_trigger", "crypt_delay", "crypt_message", "crypt_party_chat")

        gatedToggle("door_highlight", default = true, to = "dungeon_highlights")
        settings("dungeon_highlights", "locked_door_color", "openable_door_color")

        gatedToggle("any_key_closes_chest", default = false, to = "secret_clicks")
    }
    from("teammate_name_tags", enabledByDefault = false) {
        feature("dungeon_teammates")
        gatedToggle("class_name_tags", default = true, to = "dungeon_teammates")
        setting("class_prefix", to = "dungeon_teammates")
    }
    from("dungeon_utility", enabledByDefault = true) {
        feature("secret_clicks")
        settings(
            "secret_clicks", "secret_chime", "secret_pitch", "secret_boxes", "secret_box_color", "locked_box_color",
            "secret_box_seconds",
        )

        feature("ragnarock")
        settings("ragnarock", "ragnarock_timer", "ragnarock_popup", "ragnarock_cancel_alert")

        feature("gyrokinetic_wand")
        settings("gyrokinetic_wand", "gyro_timer", "gyro_preview", "gyro_ready_color", "gyro_cooldown_color")

        feature("tactical_insertion")
        settings("tactical_insertion", "tac_timer", "tac_start_box", "tac_box_color")

        feature("dungeon_item_cooldowns")
        settings("dungeon_item_cooldowns", "breaker_charges", "utility_hud")
    }
}
