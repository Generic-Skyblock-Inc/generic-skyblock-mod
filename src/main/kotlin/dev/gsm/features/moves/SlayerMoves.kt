package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves

private const val SLAYER = "slayer"

internal fun ConfigMoves.Builder.slayerMoves() {
    from("slayer_tracker", enabledByDefault = false) {
        feature(SLAYER)
        gatedToggle("quest_tracker", default = true, to = SLAYER)
        gatedOn("spawn_alert", default = true, to = SLAYER, renamed = "spawn_and_kill_popups")
        settings(SLAYER, "slayer", "quest_warning", "boss_soon_alert", "boss_soon_percent", "cocoon_alert", "kill_time_message",
            "spawn_time_message", "call_maddox_on_fail", "call_maddox_on_kill", "unclaimed_rewards")
    }
    from("slayer_boss_fight", enabledByDefault = true) {
        feature(SLAYER)
        bossFightSwitches()
        settings(SLAYER, "boss_hud", "boss_color", "miniboss_color", "big_boy_color", "quest_minibosses_only")
    }
    from("tarantula_slayer", enabledByDefault = true) {
        feature(SLAYER)
        gatedOff("tarantula_slayer", default = true, to = SLAYER)
        settings(SLAYER, "egg_sac_hits", "hatchling_alert")
    }
    from("voidgloom_slayer", enabledByDefault = true) {
        feature(SLAYER)
        gatedOff("voidgloom_slayer", default = true, to = SLAYER)
        settings(SLAYER, "voidgloom_helpers", "beacon_color", "lazer_timer")
    }
    from("inferno_slayer", enabledByDefault = true) {
        feature(SLAYER)
        gatedOff("inferno_slayer", default = true, to = SLAYER)
        settings(SLAYER, "blaze_helpers", "fire_pits_warning", "demon_hud", "dagger_hint", "attunement_highlights")
    }
    from("riftstalker_slayer", enabledByDefault = true) {
        feature(SLAYER)
        gatedOff("riftstalker_slayer", default = true, to = SLAYER)
        settings(SLAYER, "holy_ice_alert", "holy_ice_delay", "killer_spring_highlight")
    }
    from("slayer_boss", enabledByDefault = true) {
        bossFightSwitches()
        settings(SLAYER, "boss_hud", "boss_color", "quest_minibosses_only")

        gatedOff("tarantula_slayer", default = true, to = SLAYER)
        settings(SLAYER, "egg_sac_hits", "hatchling_alert")

        gatedToggle("voidgloom_helpers", default = true, to = SLAYER)
        setting("beacon_color", to = SLAYER)

        gatedToggle("blaze_helpers", default = true, to = SLAYER)
        gatedToggle("fire_pits_warning", default = true, to = SLAYER)
        gatedToggle("demon_hud", default = true, to = SLAYER)
        gatedToggle("dagger_hint", default = true, to = SLAYER)

        gatedOff("vampire_helpers", default = true, to = SLAYER, renamed = "riftstalker_slayer")
        settings(SLAYER, "holy_ice_alert", "holy_ice_delay", "killer_spring_highlight")
    }
    from("slayer_helpers", enabledByDefault = false) {
        gatedToggle("lazer_timer", default = true, to = SLAYER)
        gatedToggle("attunement_highlights", default = true, to = SLAYER)

        feature("slayer_cleanup")
        settings("slayer_cleanup", "hide_miniboss_spawn_chat", "hide_attunement_spam", "hide_boss_particles",
            "hide_sven_pup_names", "mute_wolf_sounds", "mute_spider_sounds", "mute_blaze_sounds", "mute_enderman_sounds")

        gatedToggle("call_maddox_on_fail", default = true, to = SLAYER)
        gatedToggle("call_maddox_on_kill", default = false, to = SLAYER)
        gatedToggle("quest_warning", default = true, to = SLAYER)
        gatedToggle("unclaimed_rewards", default = true, to = SLAYER)
    }
}

private fun ConfigMoves.Source.bossFightSwitches() {
    for (toggle in listOf(
        "show_boss_hud", "spawn_and_kill_popups", "miniboss_alert", "highlight_boss", "highlight_miniboss", "highlight_big_boys",
    )) {
        gatedOff(toggle, default = true, to = SLAYER)
    }
}
