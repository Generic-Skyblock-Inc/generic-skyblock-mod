package dev.gsm.features.events

import dev.gsm.core.config.ConfigMoves

internal fun ConfigMoves.Builder.eventMoves() {
    from("seasonal_events", enabledByDefault = true) {
        feature("spooky_festival")
        settings("spooky_festival", "spooky_hud", "primal_fear_alert", "math_solver", "spooky_chest_alert", "spooky_chest_sound")
        feature("winter_island")
        settings("winter_island", "winter_hud", "jyrre_timer", "jyrre_expired_alert", "frozen_treasure")
        feature("cakes")
        settings("cakes", "cakes_hud", "new_year_cake_reminder", "new_year_cake_helper", "century_cake_alert")
        feature("century_raffle")
        settings("century_raffle", "raffle_reminder", "raffle_tasks")
    }
    from("hoppity", enabledByDefault = true) {
        feature("hoppitys_hunt")
        settings(
            "hoppitys_hunt",
            "hoppity_hud", "egg_spawn_alerts", "egg_locator", "egg_finder", "compact_chat", "call_warning", "event_summary",
        )
        feature("chocolate_factory")
        gatedToggle("factory_best_upgrade", default = true, to = "chocolate_factory")
        gatedToggle("stray_rabbit_alert", default = true, to = "chocolate_factory")
        gatedToggle("stray_rabbit_sound", default = true, to = "chocolate_factory")
        gatedToggle("time_tower_reminder", default = true, to = "chocolate_factory")
    }
    from("chocolate_factory_stats", enabledByDefault = true) {
        feature("chocolate_factory")
        gatedToggle("show_stats", default = true, to = "chocolate_factory")
        settings("chocolate_factory", "lines", "stats_hud", "barn_warning_space")
        gatedToggle("barn_warning", default = true, to = "chocolate_factory")
        gatedToggle("upgrade_ready_alert", default = false, to = "chocolate_factory")
    }
    from("chocolate_shop_price", enabledByDefault = true) {
        feature("chocolate_factory")
        gatedToggle("shop_price", default = true, to = "chocolate_factory")
        setting("rows_shown", to = "chocolate_factory")
    }
}
