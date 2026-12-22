package dev.gsm.features.moves

import dev.gsm.core.config.ConfigMoves
import dev.gsm.features.chat.ChatRule
import dev.gsm.features.chat.ChatRuleCodec
import dev.gsm.features.chat.RuleAction
import dev.gsm.features.chat.RuleMatch
import kotlinx.serialization.json.JsonPrimitive

private const val RULESET = "chat_ruleset"
private const val RULES = "rules"
private val slots = 1..3

private val slotDefaults: Map<String, JsonPrimitive> = buildMap {
    for (slot in slots) {
        put("notify_${slot}_pattern", JsonPrimitive(""))
        put("notify_${slot}_regex", JsonPrimitive(false))
        put("notify_${slot}_title", JsonPrimitive(""))
        put("notify_${slot}_sound", JsonPrimitive(true))
        put("rule_${slot}_pattern", JsonPrimitive(""))
        put("rule_${slot}_replacement", JsonPrimitive(""))
    }
}

internal val chatRuleSlotSettings: Set<String> = slotDefaults.keys

internal fun ConfigMoves.Builder.chatRuleSlotMoves() {
    fromLive(RULESET, enabledByDefault = true) {
        steps += ConfigMoves.Step(RULESET, RULES, gated = false, claims = true) { old ->
            val known = ChatRuleCodec.decode(old.text(RULES))
            val moved = old.slotRules().filter { rule -> known.none(rule::sameAs) }
            if (moved.isEmpty()) null else JsonPrimitive(ChatRuleCodec.encode(known + moved))
        }
        for ((id, default) in slotDefaults) {
            steps += ConfigMoves.Step(RULESET, id, gated = false, claims = true) { old ->
                default.takeIf { (old.settings[id] ?: default) != default }
            }
        }
    }
}

private fun ConfigMoves.OldRecord.slotRules(): List<ChatRule> = (slots.map(::messageRule) + slots.map(::notification)).filterNot(ChatRule::isBlank)

private fun ConfigMoves.OldRecord.messageRule(slot: Int): ChatRule {
    val replacement = text("rule_${slot}_replacement").trim()
    return ChatRule(
        match = text("rule_${slot}_pattern"), mode = RuleMatch.REGEX, matchCase = true,
        action = if (replacement.isEmpty()) RuleAction.HIDE else RuleAction.REPLACE, text = replacement,
        enabled = switchedOn("message_rules", default = false),
    )
}

private fun ConfigMoves.OldRecord.notification(slot: Int): ChatRule {
    val regex = switchedOn("notify_${slot}_regex", default = false)
    return ChatRule(
        match = text("notify_${slot}_pattern").trim(), mode = if (regex) RuleMatch.REGEX else RuleMatch.CONTAINS, matchCase = regex,
        action = RuleAction.ALERT, text = text("notify_${slot}_title").trim(), sound = switchedOn("notify_${slot}_sound", default = true),
        enabled = switchedOn("notifications", default = false),
    )
}

private fun ConfigMoves.OldRecord.text(id: String): String = (settings[id] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
