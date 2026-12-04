package dev.gsm.features.mining

import dev.gsm.core.config.ConfigMoves

internal fun ConfigMoves.Builder.miningMoves() {
    from("glacite_cold", enabledByDefault = false) {
        feature("cold")
        settings("cold", "cold", "cold_overlay", "cold_overlay_start", "cold_overlay_opacity", "cold_alert", "cold_threshold")
        gatedToggle("show_commissions", default = false, to = "commission_waypoints")
        gatedToggle("hide_done_commissions", default = false, to = "commission_waypoints")
        setting("commissions", to = "commission_waypoints")
        gatedToggle("mineshaft_alert", default = true, to = "mineshaft")
    }
}
