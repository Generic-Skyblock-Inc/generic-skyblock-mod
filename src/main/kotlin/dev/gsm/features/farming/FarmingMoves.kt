package dev.gsm.features.farming

import dev.gsm.core.config.ConfigMoves

internal fun ConfigMoves.Builder.farmingMoves() {
    from("farming_stats", enabledByDefault = false) {
        feature("crop_milestones")
        settings("crop_milestones", "crop_milestone", "best_crops", "best_crop_count")
        feature("farming_fortune")
        setting("farming_fortune", to = "farming_fortune")
        feature("yaw_and_pitch")
        settings("yaw_and_pitch", "yaw_pitch", "angle_hints")
        feature("rare_crops")
        settings("rare_crops", "rare_crops", "hide_rare_crop_chat")
    }
    from("composter", enabledByDefault = false) {
        settings("garden_alerts", "low_alert", "low_organic_matter", "low_fuel")
    }
    from("skyblock_events", enabledByDefault = false) {
        setting("jacob_countdown_alert", to = "garden_alerts")
    }
}
