package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import kotlinx.serialization.json.JsonPrimitive

internal fun ConfigMoves.Builder.generalMoves() {
    from("forge_tracker", enabledByDefault = true) {
        feature("forge")
        settings("forge", "forge_hud", "forge_ready_alerts")
        gatedToggle("sky_mall_alerts", default = true, to = "mining_events")
        setting("sky_mall_alert_perks", to = "mining_events")
    }
    from("status_hud", enabledByDefault = false) {
        feature("system_info_hud")
        settings(
            "system_info_hud",
            "system_hud", "show_fps", "show_ping", "show_coords", "show_facing", "show_tps", "show_cps", "show_day", "show_clock",
            "clock_format",
        )
        feature("purse_and_buffs_hud")
        settings("purse_and_buffs_hud", "buffs_hud", "show_purse", "show_bits", "show_cookie", "show_god_pot", "show_area")
    }
    from("lore_extras", enabledByDefault = false) {
        toggleToFeature("enchant_colors", default = true, to = "enchant_colors")
        settings(
            "enchant_colors",
            "perfect_color", "great_color", "good_color", "poor_color", "ultimate_color", "bold_perfect", "arabic_levels",
        )
        feature("tooltip_info")
        settings("tooltip_info", "countdown_ends", "dye_hex", "missing_enchants", "missing_on_shift")
    }
    from("item_charges", enabledByDefault = false) {
        feature("item_charge_badges")
        settings("item_charge_badges", "tickers", "sceptre_hits", "sword_kills")
        toggleToFeature("soulflow", default = true, to = "soulflow_hud")
        setting("soulflow_hud", to = "soulflow_hud")
    }
    from("sack_display", enabledByDefault = false) {
        feature("sacks")
        gatedToggle("display", default = true, to = "sacks")
        settings("sacks", "hud", "items", "max_items", "show_value")
    }
    from("sack_notification", enabledByDefault = false) {
        feature("sacks")
        gatedToggle("chat_items", default = true, to = "sacks")
        gatedSetting("items", default = JsonPrimitive("Glossy Gemstone"), to = "sacks")
    }
    from("sack_value", enabledByDefault = false) {
        feature("sacks")
        gatedToggle("chat_value", default = true, to = "sacks")
        setting("minimum_value", to = "sacks")
    }
    from("dungeon_item_cooldowns", enabledByDefault = true) {
        feature("item_cooldowns")
        gatedToggle("breaker_charges", default = true, to = "item_cooldowns")
        setting("utility_hud", to = "item_cooldowns", renamed = "hud")
    }
    from("gyrokinetic_wand", enabledByDefault = true) {
        setting("gyro_timer", to = "item_cooldowns")
    }
    from("ragnarock", enabledByDefault = true) {
        setting("ragnarock_timer", to = "item_cooldowns")
    }
    from("tactical_insertion", enabledByDefault = true) {
        setting("tac_timer", to = "item_cooldowns")
    }
}
