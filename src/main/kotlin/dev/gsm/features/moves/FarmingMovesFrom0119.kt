package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import dev.gsm.core.config.ConfigMoves.ListedToggle
import dev.gsm.features.farming.GardenPlotsPart
import dev.gsm.features.farming.PestAlert
import dev.gsm.features.farming.PestHighlightColor
import dev.gsm.features.farming.PestPart

private const val PLOTS = "plots"
private const val PLOT_PARTS = "parts"

private val pestLists = mapOf(
    "show" to listOf(
        ListedToggle("pest_hud", true, PestPart.HUD.label),
        ListedToggle("show_bait_type", true, PestPart.BAIT_TARGETS.label),
        ListedToggle("highlight_pests", true, PestPart.HIGHLIGHT.label),
        ListedToggle("stereo_helper", true, PestPart.STEREO_HELPER.label),
        ListedToggle("infested_borders", true, PestPart.INFESTED_BORDERS.label),
        ListedToggle("pest_finder", true, PestPart.INFESTED_WAYPOINTS.label),
        ListedToggle("vacuum_guess", true, PestPart.VACUUM_TRAIL.label),
        ListedToggle("profit_tracker", false, PestPart.PROFIT_TRACKER.label),
    ),
    "alerts" to listOf(
        ListedToggle("spawn_alert", true, PestAlert.SPAWN.label),
        ListedToggle("spawn_alert", true, PestAlert.TRAP_FULL.label),
        ListedToggle("spawn_alert", true, PestAlert.TRAP_NO_BAIT.label),
        ListedToggle("pest_warning", true, PestAlert.HIGH_PESTS.label),
        ListedToggle("cooldown_alert", false, PestAlert.COOLDOWN.label),
        ListedToggle("spray_expired_alert", false, PestAlert.SPRAY_EXPIRED.label),
        ListedToggle("crop_fever_alert", true, PestAlert.CROP_FEVER.label),
        ListedToggle("coin_rain_overlay", true, PestAlert.COIN_RAIN.label),
    ),
    "highlight_colors" to listOf(
        ListedToggle("contest", true, PestHighlightColor.CONTEST.label),
        ListedToggle("vinyl", true, PestHighlightColor.VINYL.label),
    ),
)

internal fun ConfigMoves.Builder.farmingMovesFrom0119() {
    fromLive("pests", enabledByDefault = false) {
        for ((key, toggles) in pestLists) ownTogglesToList(key, *toggles.toTypedArray())
    }
    from("plots_widget", enabledByDefault = false) {
        feature(PLOTS)
        gatedSelection(PLOTS, PLOT_PARTS, GardenPlotsPart.PLOT_MAP.label)
    }
    from("plot_borders", enabledByDefault = false) {
        feature(PLOTS)
        gatedSelection(PLOTS, PLOT_PARTS, GardenPlotsPart.PLOT_BORDER.label)
        setting("border_color", to = PLOTS)
    }
}
