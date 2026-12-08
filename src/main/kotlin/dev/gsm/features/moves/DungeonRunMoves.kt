package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import dev.gsm.features.dungeons.RunTimerLine
import dev.gsm.features.dungeons.run.RunSummaryPart

private const val SUMMARY_PARTS = "parts"
private const val TIMER_LINES = "lines"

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
            "room_info", "room_cleared_alert", "room_secrets_alert", "rare_room_alert", "room_time_hud", "room_info", "room_info_hud",
        )
        setting("room_splits", to = "room_info", renamed = "room_time")

        feature("run_summary")
        gatedSelection("run_summary", SUMMARY_PARTS)
        toggleToSelection("run_summary", default = true, to = "run_summary", key = SUMMARY_PARTS, RunSummaryPart.SCORE.label)
        toggleToSelection("room_splits", default = false, to = "run_summary", key = SUMMARY_PARTS, RunSummaryPart.ROOM_SPLITS.label)
        setting("hide_hypixel_summary", to = "run_summary")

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
    from("run_splits", enabledByDefault = false) {
        feature("run_timer")
        gatedSelection("run_timer", TIMER_LINES, RunTimerLine.SPLITS.label)
        settings("run_timer", "hud", "show_deltas")
        toggleToFeature("chat_summary", default = true, to = "run_summary")
        toggleToSelection("chat_summary", default = true, to = "run_summary", key = SUMMARY_PARTS, RunSummaryPart.RUN_TIME.label)
    }
    from("dungeon_timers", enabledByDefault = false) {
        feature("dungeon_timer_huds")
        settings(
            "dungeon_timer_huds", "ability_cooldowns", "ability_hud", "spring_boots", "spring_hud", "key_timer", "key_hud",
            "requeue_cooldown", "requeue_hud",
        )
        toggleToFeature("run_timer", default = true, to = "run_timer")
        toggleToSelection(
            "run_timer", default = true, to = "run_timer", key = TIMER_LINES,
            RunTimerLine.IN_GAME_TIME.label, RunTimerLine.LAG.label, RunTimerLine.SOLO_300.label,
        )
        setting("run_hud", to = "run_timer", renamed = "hud")
    }
    from("player_secrets_tracker", enabledByDefault = false) {
        feature("player_secrets")
        settings("player_secrets", "hud", "party_chat")
        toggleToFeature("send_chat", default = true, to = "run_summary")
        toggleToSelection("send_chat", default = true, to = "run_summary", key = SUMMARY_PARTS, RunSummaryPart.PLAYER_SECRETS.label)
    }
    fromLive("run_summary", enabledByDefault = false) {
        gatedSelection("run_summary", SUMMARY_PARTS)
        toggleToSelection("run_summary", default = true, to = "run_summary", key = SUMMARY_PARTS, RunSummaryPart.SCORE.label)
    }
    fromLive("room_info", enabledByDefault = false) {
        setting("room_splits", to = "room_info", renamed = "room_time")
        toggleToFeature("room_splits", default = false, to = "run_summary")
        toggleToSelection("room_splits", default = false, to = "run_summary", key = SUMMARY_PARTS, RunSummaryPart.ROOM_SPLITS.label)
    }
    fromLive("dungeon_boss", enabledByDefault = true) {
        toggleToFeature("phase_times_chat", default = false, to = "run_summary")
        toggleToSelection("phase_times_chat", default = false, to = "run_summary", key = SUMMARY_PARTS, RunSummaryPart.PHASE_TIMES.label)
    }
    fromLive("dungeon_score", enabledByDefault = false) {
        toggleToFeature("show_splits", default = false, to = "run_timer")
        toggleToSelection("show_splits", default = false, to = "run_timer", key = TIMER_LINES, RunTimerLine.SPLITS.label)
    }
    from("dungeon_utility", enabledByDefault = true) {
        feature("secret_clicks")
        settings(
            "secret_clicks", "secret_chime", "secret_pitch", "secret_boxes", "secret_box_color", "locked_box_color",
            "secret_box_seconds",
        )

        feature("ragnarock")
        settings("ragnarock", "ragnarock_popup", "ragnarock_cancel_alert")

        feature("gyrokinetic_wand")
        settings("gyrokinetic_wand", "gyro_preview", "gyro_ready_color", "gyro_cooldown_color")

        feature("tactical_insertion")
        settings("tactical_insertion", "tac_start_box", "tac_box_color")

        settings("item_cooldowns", "ragnarock_timer", "gyro_timer", "tac_timer", "breaker_charges")
        setting("utility_hud", to = "item_cooldowns", renamed = "hud")
    }
}
