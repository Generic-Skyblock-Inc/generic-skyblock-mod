package dev.gsm.features.slayers

import dev.gsm.core.config.ConfigMoves

internal fun ConfigMoves.Builder.slayerMoves() {
    from("slayer_boss", enabledByDefault = true) {
        feature("slayer_boss_fight")
        settings("slayer_boss_fight", "boss_hud", "spawn_and_kill_popups", "highlight_boss", "boss_color",
            "highlight_miniboss", "quest_minibosses_only")

        feature("tarantula_slayer")
        settings("tarantula_slayer", "egg_sac_hits", "hatchling_alert")

        feature("voidgloom_slayer")
        gatedToggle("voidgloom_helpers", default = true, to = "voidgloom_slayer")
        setting("beacon_color", to = "voidgloom_slayer")

        feature("inferno_slayer")
        gatedToggle("blaze_helpers", default = true, to = "inferno_slayer")
        gatedToggle("fire_pits_warning", default = true, to = "inferno_slayer")
        gatedToggle("demon_hud", default = true, to = "inferno_slayer")
        gatedToggle("dagger_hint", default = true, to = "inferno_slayer")

        toggleToFeature("vampire_helpers", default = true, to = "riftstalker_slayer")
        settings("riftstalker_slayer", "holy_ice_alert", "holy_ice_delay", "killer_spring_highlight")
    }
    from("slayer_helpers", enabledByDefault = false) {
        feature("voidgloom_slayer")
        gatedToggle("lazer_timer", default = true, to = "voidgloom_slayer")

        feature("inferno_slayer")
        gatedToggle("attunement_highlights", default = true, to = "inferno_slayer")

        feature("slayer_cleanup")
        settings("slayer_cleanup", "hide_miniboss_spawn_chat", "hide_attunement_spam", "hide_boss_particles",
            "hide_sven_pup_names", "mute_wolf_sounds", "mute_spider_sounds", "mute_blaze_sounds", "mute_enderman_sounds")

        gatedToggle("call_maddox_on_fail", default = true, to = "slayer_tracker")
        gatedToggle("call_maddox_on_kill", default = false, to = "slayer_tracker")
        gatedToggle("quest_warning", default = true, to = "slayer_tracker")
        gatedToggle("unclaimed_rewards", default = true, to = "slayer_tracker")
    }
}
