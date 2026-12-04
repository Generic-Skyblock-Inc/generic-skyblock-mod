package dev.gsm.features.general

import dev.gsm.core.config.ConfigMoves

internal fun ConfigMoves.Builder.chatMoves() {
    from("chat_utils", enabledByDefault = true) {
        toggleToFeature("auto_gg", default = false, to = "auto_gg")
        toggleToFeature("compact_duplicates", default = false, to = "compact_chat")
        setting("stack_duplicates", to = "compact_chat")
        toggleToFeature("emote_shortcuts", default = false, to = "chat_emotes")
        gatedToggle("hide_join_leave_spam", default = false, to = "chat_filter")
        toggleToFeature("hide_join_leave_spam", default = false, to = "chat_filter")
        toggleToFeature("hide_empty_lines", default = false, to = "chat_filter")
        toggleToFeature("hide_watchdog", default = false, to = "chat_filter")
        toggleToFeature("hide_tips", default = false, to = "chat_filter")
    }
    from("chat_rules", enabledByDefault = false) {
        settings("chat_filter", "built_in", "built_in_hub_only")
    }
}
