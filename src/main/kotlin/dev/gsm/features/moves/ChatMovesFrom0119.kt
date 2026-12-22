package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import dev.gsm.features.chat.ChatTools
import kotlinx.serialization.json.JsonPrimitive

private const val CHAT_TOOLS = "chat_tools"

private val chatToolsSwitches = listOf("copy_right_click", "copy_ctrl_click", "smooth_scroll", "timestamps", "keep_on_disconnect")
private val chatToolsKeys = listOf("copy_key", "peek_key", "search_key")

internal fun ConfigMoves.Builder.chatMovesFrom0119() {
    fromLive(CHAT_TOOLS, enabledByDefault = false) {
        chatToolsSwitches.forEach { offWhenMergedOn(it) }
        chatToolsKeys.forEach { offWhenMergedOn(it, JsonPrimitive("")) }
        offWhenMergedOn("history_lines", JsonPrimitive(ChatTools.VANILLA_HISTORY.toDouble()))
    }
    from("chat_fade", enabledByDefault = false) {
        feature(CHAT_TOOLS)
        gatedToggle("fade_in", default = true, to = CHAT_TOOLS)
        setting("duration_ms", to = CHAT_TOOLS, renamed = "fade_time")
    }
    from("chat_image_preview", enabledByDefault = false) {
        feature(CHAT_TOOLS)
        gatedToggle("image_preview", default = true, to = CHAT_TOOLS)
        setting("hosts", to = CHAT_TOOLS, renamed = "image_hosts")
    }
    chatRuleSlotMoves()
}
