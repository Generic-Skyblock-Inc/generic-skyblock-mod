package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves

private const val CLIENT_TWEAKS = "client_tweaks"

internal fun ConfigMoves.Builder.clientTweaksMoves() {
    from("unfocused_tweaks", enabledByDefault = false) {
        feature(CLIENT_TWEAKS)
        gatedToggle("unfocused", default = true, to = CLIENT_TWEAKS)
        settings(CLIENT_TWEAKS, "mute_audio", "unfocused_volume", "limit_fps", "fps_limit")
    }
    from("loading_tweaks", enabledByDefault = false) {
        feature(CLIENT_TWEAKS)
        gatedToggle("skip_loading_screens", default = true, to = CLIENT_TWEAKS)
        settings(CLIENT_TWEAKS, "skip_splash_fade", "skip_world_loading")
    }
    from("time_changer", enabledByDefault = false) {
        feature(CLIENT_TWEAKS)
        gatedToggle("time_override", default = true, to = CLIENT_TWEAKS)
        settings(CLIENT_TWEAKS, "preset", "custom_ticks")
    }
    from("camera_tweaks", enabledByDefault = false) {
        feature(CLIENT_TWEAKS)
        gatedToggle("camera", default = true, to = CLIENT_TWEAKS)
        settings(CLIENT_TWEAKS, "third_person_distance", "skip_front_camera")
    }
}
