package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import kotlinx.serialization.json.JsonPrimitive

internal fun ConfigMoves.Builder.chatMoves() {
    from("compact_chat", enabledByDefault = false) {
        feature("chat_filter")
        gatedSetting("compact_duplicates", default = JsonPrimitive(true), to = "chat_filter")
        setting("stack_duplicates", to = "chat_filter")
    }
    from("chat_utils", enabledByDefault = true) {
        toggleToFeature("auto_gg", default = false, to = "auto_gg")
        toggleToFeature("compact_duplicates", default = false, to = "chat_filter")
        gatedToggle("compact_duplicates", default = false, to = "chat_filter")
        setting("stack_duplicates", to = "chat_filter")
        gatedToggle("hide_join_leave_spam", default = false, to = "chat_filter")
        toggleToFeature("hide_join_leave_spam", default = false, to = "chat_filter")
        toggleToFeature("hide_empty_lines", default = false, to = "chat_filter")
        toggleToFeature("hide_watchdog", default = false, to = "chat_filter")
        toggleToFeature("hide_tips", default = false, to = "chat_filter")
    }
    from("chat_rules", enabledByDefault = false) {
        settings("chat_filter", "built_in", "built_in_hub_only")
        feature("chat_ruleset")
        gatedToggle("notifications", default = true, to = "chat_ruleset")
        gatedToggle("message_rules", default = true, to = "chat_ruleset")
        settings(
            "chat_ruleset",
            "notify_1_pattern", "notify_1_regex", "notify_1_title", "notify_1_sound",
            "notify_2_pattern", "notify_2_regex", "notify_2_title", "notify_2_sound",
            "notify_3_pattern", "notify_3_regex", "notify_3_title", "notify_3_sound",
            "rule_1_pattern", "rule_1_replacement", "rule_2_pattern", "rule_2_replacement",
            "rule_3_pattern", "rule_3_replacement",
        )
    }
    from("chat_mentions", enabledByDefault = true) {
        feature("chat_ruleset")
        gatedToggle("mentions", default = true, to = "chat_ruleset")
        settings("chat_ruleset", "own_name", "words", "highlight", "highlight_color", "sound", "toast")
    }
    from("text_replacer", enabledByDefault = false) {
        feature("chat_ruleset")
        gatedToggle("replace_text", default = true, to = "chat_ruleset")
        setting("replacements", to = "chat_ruleset")
    }
}
