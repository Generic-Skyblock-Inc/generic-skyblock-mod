package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import dev.gsm.features.farming.GardenHudLine
import dev.gsm.features.farming.VisitorRarity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

private const val GARDEN_HUD = "garden_info_hud"
private const val GARDEN_HUD_LINES = "lines"
private const val VISITORS = "visitors"
private const val PESTS = "pests"

private fun ConfigMoves.Source.gardenHudLines(vararg lines: GardenHudLine) {
    feature(GARDEN_HUD)
    gatedSelection(GARDEN_HUD, GARDEN_HUD_LINES, *lines.map { it.label }.toTypedArray())
}

internal fun ConfigMoves.Builder.farmingMoves() {
    from("farming_stats", enabledByDefault = false) {
        feature("crop_milestones")
        settings("crop_milestones", "crop_milestone", "best_crops", "best_crop_count")
        gardenHudLines(GardenHudLine.FARMING_FORTUNE, GardenHudLine.CROP_FORTUNE)
        feature("yaw_and_pitch")
        settings("yaw_and_pitch", "yaw_pitch", "angle_hints")
        feature("rare_crops")
        settings("rare_crops", "rare_crops", "hide_rare_crop_chat")
    }
    from("garden_hud", enabledByDefault = true) {
        gardenHudLines(
            GardenHudLine.VISITORS, GardenHudLine.NEXT_VISITOR, GardenHudLine.COMPOSTER, GardenHudLine.SPRAY,
            GardenHudLine.JACOB_CONTEST, GardenHudLine.FARMING_FORTUNE, GardenHudLine.CROPS_PER_HOUR, GardenHudLine.COINS_PER_HOUR,
        )
        setting("garden_hud", to = GARDEN_HUD)
    }
    from("composter", enabledByDefault = false) {
        feature("composter_menu")
        settings("composter_menu", "overlay", "mute_composter_sounds")
        gardenHudLines(GardenHudLine.COMPOSTER, GardenHudLine.COMPOSTER_LEVELS)
        settings("garden_alerts", "low_alert", "low_organic_matter", "low_fuel")
    }
    from("farming_fortune", enabledByDefault = false) {
        gardenHudLines(GardenHudLine.FARMING_FORTUNE, GardenHudLine.CROP_FORTUNE)
    }
    from("crop_money_per_hour", enabledByDefault = false) {
        gardenHudLines(GardenHudLine.CROP_MONEY)
        settings(GARDEN_HUD, "price_source", "rows")
    }
    from("garden_level", enabledByDefault = false) {
        gardenHudLines(GardenHudLine.GARDEN_LEVEL)
    }
    from("farming_weight", enabledByDefault = false) {
        gardenHudLines(GardenHudLine.FARMING_WEIGHT)
    }
    from("skyblock_events", enabledByDefault = false) {
        setting("jacob_countdown_alert", to = "garden_alerts")
    }
    from("garden_visitors", enabledByDefault = false) {
        feature(VISITORS)
        gatedToggle("show_stats", default = true, to = VISITORS)
        settings(VISITORS, "visitor_stats", "drop_lines")
        gatedSetting(
            "alert_rarities",
            default = JsonArray(listOf(VisitorRarity.LEGENDARY, VisitorRarity.MYTHIC, VisitorRarity.SPECIAL).map { JsonPrimitive(it.label) }),
            to = VISITORS,
        )
        gatedToggle("charmed_alert", default = true, to = VISITORS)
        gatedToggle("compact_chat", default = false, to = VISITORS)
        gatedToggle("hide_dialogue", default = false, to = VISITORS)
    }
    from("visitor_prices", enabledByDefault = true) {
        feature(VISITORS)
        gatedToggle("show_offer_profit", default = true, to = VISITORS)
        settings(VISITORS, "max_coins_per_copper", "copper_value_coins", "rare_reward_warning")
    }
    from("visitor_shopping_list", enabledByDefault = false) {
        feature(VISITORS)
        gatedToggle("show_shopping_list", default = true, to = VISITORS)
        settings(VISITORS, "shopping_list", "show_prices", "show_inventory", "show_new_visitors", "outside_garden")
    }
    from("pest_tracker", enabledByDefault = false) {
        feature(PESTS)
        gatedToggle("pest_hud", default = true, to = PESTS)
        settings(PESTS, "pests", "show_bait_type")
        gatedToggle("spawn_alert", default = true, to = PESTS)
        gatedToggle("pest_warning", default = true, to = PESTS)
        gatedToggle("cooldown_alert", default = false, to = PESTS)
        gatedToggle("spray_expired_alert", default = false, to = PESTS)
        gatedToggle("crop_fever_alert", default = true, to = PESTS)
        gatedToggle("coin_rain_overlay", default = true, to = PESTS)
    }
    from("pest_highlighter", enabledByDefault = false) {
        feature(PESTS)
        gatedToggle("highlight_pests", default = true, to = PESTS)
        settings(PESTS, "pest_color", "contest", "vinyl")
        gatedToggle("stereo_helper", default = true, to = PESTS)
    }
    from("pest_profit_tracker", enabledByDefault = false) {
        feature(PESTS)
        gatedToggle("profit_tracker", default = true, to = PESTS)
        settings(PESTS, "pest_profit", "rows", "hide_chat")
    }
    from("garden_plots", enabledByDefault = false) {
        toggleToFeature("current_border", default = true, to = "plot_borders")
        setting("border_color", to = "plot_borders")
        for (marker in listOf("infested_borders", "pest_finder", "vacuum_guess")) {
            toggleToFeature(marker, default = true, to = PESTS)
            gatedToggle(marker, default = true, to = PESTS)
        }
        setting("infested_color", to = PESTS)
    }
}
