package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves

private const val CLIENT_TWEAKS = "client_tweaks"

internal fun ConfigMoves.Builder.clientTweaksMovesFrom0119() {
    fromLive(CLIENT_TWEAKS, enabledByDefault = false) {
        listOf("unfocused", "skip_loading_screens", "time_override", "camera").forEach { offWhenMergedOn(it) }
    }
    from("arrow_fix", enabledByDefault = false) {
        feature(CLIENT_TWEAKS)
        gatedToggle("arrow_fix", default = true, to = CLIENT_TWEAKS)
    }
    from("smooth_teleport", enabledByDefault = false) {
        feature(CLIENT_TWEAKS)
        gatedToggle("smooth_teleport", default = true, to = CLIENT_TWEAKS)
        setting("duration", to = CLIENT_TWEAKS, renamed = "glide_time")
    }
}
