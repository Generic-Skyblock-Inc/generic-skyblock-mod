package dev.gsm.features.foraging

import dev.gsm.core.config.ConfigMoves

internal fun ConfigMoves.Builder.foragingMoves() {
    from("foraging_helpers", enabledByDefault = true) {
        feature("tree_progress")
        settings(
            "tree_progress", "tree_felled_alert", "sweep_overlay", "sweep_overlay_color", "sweep_details", "hide_sweep_chat",
            "sweep_details_hud", "tree_progress", "tree_progress_axe_only", "mute_tree_breaking", "tree_progress_hud",
        )
        feature("hotf")
        settings("hotf", "hotf_levels", "hotf_highlight", "hotf_reminder")
        feature("galatea")
        settings(
            "galatea", "forest_temple_solver", "tuner_solver", "lushlilac_highlight", "sea_lumies_highlight", "sea_lumies_minimum",
            "silence_phantoms", "mute_fusion_machine",
        )
        feature("torrhus_canyon")
        settings(
            "torrhus_canyon", "desert_temple_solver", "honeyhive_highlight", "ruby_veilshroom_highlight", "honeyhive_reminder",
            "honeyhive_cooldown", "queen_bee_alert",
        )
    }
    from("hunting_helpers", enabledByDefault = true) {
        feature("shard_mob_highlights")
        settings(
            "shard_mob_highlights", "highlight_hideonleaf", "hideonleaf_color", "highlight_shellwise", "shellwise_color",
            "highlight_coralot", "coralot_color", "highlight_invisibug", "invisibug_color", "highlight_birries", "birries_color",
            "highlight_hideonsun", "hideonsun_color", "highlight_blue_jay", "blue_jay_color", "highlight_cinderbat", "cinderbat_color",
        )
        toggleToFeature("lasso_timer", default = true, to = "lasso_timer")
        settings("lasso_timer", "lasso_reel_alert", "lasso_hud")
        feature("hunting_menus")
        settings("hunting_menus", "hunting_box_helper", "attribute_levels", "repeat_fusion_key", "confirm_fusion_key")
        feature("shard_labels")
        settings("shard_labels", "critter_capsule_labels", "floor_drop_labels")
    }
}
