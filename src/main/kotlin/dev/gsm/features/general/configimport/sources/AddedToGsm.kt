package dev.gsm.features.general.configimport.sources

import dev.gsm.features.chat.ChatRule
import dev.gsm.features.chat.ChatRuleCodec
import dev.gsm.features.general.configimport.ConversionContext
import dev.gsm.features.general.configimport.Convert
import dev.gsm.features.general.configimport.SKIP
import dev.gsm.features.render.NoRenderParticles

private class ChatRuleRoom(context: ConversionContext, rules: List<ChatRule>) {
    private val kept = ChatRuleCodec.decode(context.text("chat_ruleset.rules"))
    private val added = rules.distinctBy { it.copy(enabled = true) }.filter { rule -> kept.none(rule::sameAs) }
    private val room = (ChatRuleCodec.MAX_RULES - kept.size).coerceAtLeast(0)
    val joined get() = kept + added.take(room)
    val leftOut get() = added.drop(room)
}

internal fun joinedChatRules(context: ConversionContext, rules: List<ChatRule>): Any =
    if (rules.isEmpty()) SKIP else ChatRuleCodec.encode(ChatRuleRoom(context, rules).joined)

internal fun chatRulesLeftOut(from: String, context: ConversionContext, rules: List<ChatRule>): Pair<String, String>? {
    val count = ChatRuleRoom(context, rules).leftOut.size
    return if (count == 0) null else from to "$count left out, gsm keeps ${ChatRuleCodec.MAX_RULES} chat rules"
}

internal fun entriesLeftOut(switch: String, list: String, used: Int, kept: Int, reason: String): Pair<String, String>? =
    if (used <= kept) null else (if (kept == 0) switch else list) to "${used - kept} left out, $reason"

internal val hidesBlockParticles: Convert = { v, _, context ->
    if (v == true) {
        NoRenderParticles.format(NoRenderParticles.parse(context.text("no_render.particle_types")) + NoRenderParticles.BLOCK_ID)
    } else {
        SKIP
    }
}
