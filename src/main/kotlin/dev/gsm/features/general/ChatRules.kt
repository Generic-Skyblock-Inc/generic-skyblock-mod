package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ClientFeedback
import dev.gsm.util.DeadlineRegex
import dev.gsm.util.TimedMatch
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import java.util.regex.PatternSyntaxException

internal object ChatRules : Feature(
    "chat_rules", "Chat Rules", "hides or replaces messages that match your rules", Category.CHAT,
) {
    private const val CUSTOM_RULES = 3

    private val builtIn = multiSelect("built_in", "Built-in filters", ChatRulesLogic.BuiltIn.entries.map { it.label },
        ChatRulesLogic.BuiltIn.entries.mapTo(mutableSetOf()) { it.label })
        .describedAs("public player chat only")
    private val builtInHubOnly = toggle("built_in_hub_only", "Built-in filters only in the Hub", true)
    private val customRules = (1..CUSTOM_RULES).map { number ->
        group("Rule $number") {
            text("rule_${number}_pattern", "Pattern (regex)") to
                text("rule_${number}_replacement", "Replacement").describedAs("blank hides the message, & for colors")
        }
    }
    private var compiledFrom: List<Pair<String, String>>? = null
    private var compiled = emptyList<ChatRulesLogic.Rule>()
    private var replaying = false

    init {
        listen<ChatReceiveCheck>(GsmMod.events) { event ->
            if (replaying || event.message.actionbar) return@listen
            val line = event.message.plain
            if (hiddenByBuiltIn(line)) {
                event.hide()
                return@listen
            }
            val outcome = ChatRulesLogic.apply(line, rules())
            disableSlowRules(outcome.timedOut)
            when (val action = outcome.action) {
                null -> Unit
                ChatRulesLogic.Action.Hide -> event.hide()
                is ChatRulesLogic.Action.Replace -> {
                    event.hide()
                    show(action.text)
                }
            }
        }
    }

    private fun hiddenByBuiltIn(line: String): Boolean {
        if (builtInHubOnly.value && GsmMod.skyBlock.island != SkyBlockIsland.HUB) return false
        val active = ChatRulesLogic.BuiltIn.entries.filter { it.label in builtIn.value }
        return ChatRulesLogic.hiddenByBuiltIn(line, active)
    }

    private fun rules(): List<ChatRulesLogic.Rule> {
        val current = customRules.map { (pattern, replacement) -> pattern.value to replacement.value }
        if (current == compiledFrom) return compiled
        compiledFrom = current
        compiled = current.mapIndexedNotNull { index, (pattern, replacement) ->
            try {
                ChatRulesLogic.compile(pattern, replacement)
            } catch (error: PatternSyntaxException) {
                ClientFeedback.sendClientMessage("Chat rule ${index + 1} has an invalid pattern: ${error.description}")
                null
            }
        }
        return compiled
    }

    private fun disableSlowRules(slow: List<ChatRulesLogic.Rule>) {
        if (slow.isEmpty()) return
        compiled = compiled - slow.toSet()
        for (rule in slow) {
            ClientFeedback.sendClientMessage("Chat rule /${rule.pattern.pattern}/ took too long to match and was turned off")
        }
    }

    private fun show(text: String) {
        val player = Minecraft.getInstance().player ?: return
        replaying = true
        try {
            player.sendSystemMessage(Component.literal(text))
        } finally {
            replaying = false
        }
    }
}

internal object ChatRulesLogic {
    enum class BuiltIn(val label: String, val pattern: Regex) {
        TRADE_ADS("Trade ads", Regex("""\b(?:selling|buying|wt[sb]|trading)\b|/visit\b|\bvisit me\b|/ah\b|\bmy ah\b|\b(?:/p|party) me\b""", RegexOption.IGNORE_CASE)),
        LOWBALLING("Lowballing", Regex("""\blow ?b(?:all(?:ing|er)?)?\b|\blbing\b""", RegexOption.IGNORE_CASE)),
        GUILD_RECRUITING("Guild recruiting", Regex("""\bguild\b.*\b(?:recruit(?:ing)?|looking for members|apply)\b|\brecruiting\b""", RegexOption.IGNORE_CASE)),
    }

    sealed interface Action {
        data object Hide : Action
        data class Replace(val text: String) : Action
    }

    data class Rule(val pattern: Regex, val replacement: String?)

    data class Outcome(val action: Action?, val timedOut: List<Rule>)

    private const val MAX_MATCH_LENGTH = 1024
    private const val MATCH_TIMEOUT_NANOS = 5_000_000L

    private val publicChat = Regex("""^(?:\[\d+]\s+)?(?:[^\w\s\[]\s+)?(?:\[[A-Z+]+]\s+)?\w{1,16}(?:\s+[^\w\s:]{1,3})?:\s(.+)$""")
    private val colorCode = Regex("""&([0-9a-fk-or])""", RegexOption.IGNORE_CASE)

    fun publicChatBody(line: String): String? {
        val clean = stripFormatting(line).trim()
        if (clean.startsWith("[NPC]")) return null
        return publicChat.matchEntire(clean)?.groupValues?.get(1)
    }

    fun hiddenByBuiltIn(line: String, active: Collection<BuiltIn>): Boolean {
        if (active.isEmpty()) return false
        val body = publicChatBody(line) ?: return false
        return active.any { it.pattern.containsMatchIn(body) }
    }

    fun compile(pattern: String, replacement: String): Rule? {
        if (pattern.isBlank()) return null
        val text = replacement.trim().takeIf(String::isNotEmpty)?.let { colorCode.replace(it, "§\$1") }
        return Rule(Regex(pattern), text)
    }

    fun apply(line: String, rules: List<Rule>): Outcome {
        val clean = stripFormatting(line).trim().take(MAX_MATCH_LENGTH)
        val timedOut = mutableListOf<Rule>()
        for (rule in rules) {
            when (DeadlineRegex.containsMatchIn(rule.pattern, clean, MATCH_TIMEOUT_NANOS)) {
                TimedMatch.MATCHED -> return Outcome(rule.replacement?.let(Action::Replace) ?: Action.Hide, timedOut)
                TimedMatch.NOT_MATCHED -> Unit
                TimedMatch.TIMED_OUT -> timedOut += rule
            }
        }
        return Outcome(null, timedOut)
    }
}
