package dev.gsm.features.chat

import dev.gsm.util.ColorUtil
import dev.gsm.util.DeadlineRegex
import dev.gsm.util.TimedMatch
import dev.gsm.util.stripFormatting
import java.util.regex.PatternSyntaxException
import kotlin.math.roundToInt

internal object ChatRulesLogic {
    sealed interface Action {
        data object Hide : Action
        data class Replace(val text: String) : Action
    }

    class Rule(val source: ChatRule, val pattern: Regex?, val text: String?) {
        private val needle = when (source.mode) {
            RuleMatch.STARTS_WITH -> source.match.trimStart()
            RuleMatch.EXACT -> source.match.trim()
            else -> source.match
        }

        internal fun test(clean: String): TimedMatch {
            val ignoreCase = !source.matchCase
            val matched = when (source.mode) {
                RuleMatch.CONTAINS -> clean.contains(needle, ignoreCase)
                RuleMatch.STARTS_WITH -> clean.startsWith(needle, ignoreCase)
                RuleMatch.EXACT -> clean.equals(needle, ignoreCase)
                RuleMatch.REGEX -> return match(checkNotNull(pattern), clean)
            }
            return if (matched) TimedMatch.MATCHED else TimedMatch.NOT_MATCHED
        }
    }

    data class Outcome(val action: Action?, val timedOut: List<Rule>)

    data class AlertOutcome(val matched: List<Rule>, val timedOut: List<Rule>)

    sealed interface Preview {
        data object NoMatch : Preview
        data object TooSlow : Preview
        data object Hidden : Preview
        data class Replaced(val text: String) : Preview
        data class Alerted(val title: String, val sound: Boolean) : Preview
        data class Invalid(val reason: String) : Preview
    }

    enum class AlertSound { NOTIFICATION, MENTION }

    data class MentionOutputs(val sound: Boolean, val popup: Boolean)

    data class Alert(val title: String?, val popup: Mention?, val sound: AlertSound?)

    private const val MAX_MATCH_LENGTH = 1024
    private const val MATCH_TIMEOUT_NANOS = 5_000_000L
    private const val LINE_TINT_ALPHA = 0x40

    private val colorCode = Regex("""&([0-9a-fk-or])""", RegexOption.IGNORE_CASE)
    private val groupRef = Regex("""\\\$|\$(\d+)""")

    fun compile(rule: ChatRule): Rule? {
        if (rule.match.isBlank()) return null
        val pattern = when {
            rule.mode != RuleMatch.REGEX -> null
            rule.matchCase -> Regex(rule.match)
            else -> Regex(rule.match, RegexOption.IGNORE_CASE)
        }
        val typed = rule.text.trim().ifEmpty { rule.match.trim().takeIf { rule.action == RuleAction.ALERT } }
        return Rule(rule, pattern, typed?.let { colorCode.replace(it, "§\$1") })
    }

    fun apply(line: String, rules: List<Rule>): Outcome {
        val clean = clean(line)
        val timedOut = mutableListOf<Rule>()
        for (rule in rules) {
            if (rule.source.action == RuleAction.ALERT) continue
            when (rule.test(clean)) {
                TimedMatch.MATCHED -> return Outcome(action(rule, clean), timedOut)
                TimedMatch.NOT_MATCHED -> Unit
                TimedMatch.TIMED_OUT -> timedOut += rule
            }
        }
        return Outcome(null, timedOut)
    }

    fun alerts(line: String, rules: List<Rule>): AlertOutcome {
        if (rules.isEmpty()) return AlertOutcome(emptyList(), emptyList())
        val clean = clean(line)
        val matched = mutableListOf<Rule>()
        val timedOut = mutableListOf<Rule>()
        for (rule in rules) {
            if (rule.source.action != RuleAction.ALERT) continue
            when (rule.test(clean)) {
                TimedMatch.MATCHED -> matched += rule
                TimedMatch.NOT_MATCHED -> Unit
                TimedMatch.TIMED_OUT -> timedOut += rule
            }
        }
        return AlertOutcome(matched, timedOut)
    }

    fun preview(rule: ChatRule, sample: String): Preview {
        val compiled = try {
            compile(rule) ?: return Preview.NoMatch
        } catch (error: PatternSyntaxException) {
            return Preview.Invalid(error.description)
        }
        val clean = clean(sample)
        return when (compiled.test(clean)) {
            TimedMatch.NOT_MATCHED -> Preview.NoMatch
            TimedMatch.TIMED_OUT -> Preview.TooSlow
            TimedMatch.MATCHED ->
                if (rule.action == RuleAction.ALERT) Preview.Alerted(compiled.text.orEmpty(), rule.sound)
                else when (val action = action(compiled, clean)) {
                    Action.Hide -> Preview.Hidden
                    is Action.Replace -> Preview.Replaced(action.text)
                }
        }
    }

    fun lineTint(color: Int, alpha: Float): Int {
        val opacity = (LINE_TINT_ALPHA * alpha.coerceIn(0f, 1f)).roundToInt()
        return if (opacity == 0) 0 else ColorUtil.withAlpha(color, opacity)
    }

    private fun clean(line: String): String = stripFormatting(line).trim().take(MAX_MATCH_LENGTH)

    private fun action(rule: Rule, clean: String): Action {
        val text = rule.text?.takeIf { rule.source.action == RuleAction.REPLACE } ?: return Action.Hide
        return Action.Replace(rule.pattern?.let { expandReplacement(it, clean, text) } ?: text)
    }

    private fun expandReplacement(pattern: Regex, clean: String, replacement: String): String {
        if ('$' !in replacement) return replacement
        val found = pattern.find(clean) ?: return replacement
        return groupRef.replace(replacement) { ref ->
            if (ref.value == """\$""") "$"
            else ref.groupValues[1].toIntOrNull()?.let { found.groupValues.getOrNull(it) } ?: ref.value
        }
    }

    private fun match(pattern: Regex, text: String): TimedMatch = try {
        DeadlineRegex.containsMatchIn(pattern, text, MATCH_TIMEOUT_NANOS)
    } catch (_: StackOverflowError) {
        TimedMatch.TIMED_OUT
    }
}

internal class ChatAlerts {
    private class NotifiedLine(val clean: String, val alert: ChatRulesLogic.Alert)

    private var notified: NotifiedLine? = null

    fun received(line: String, matched: List<ChatRulesLogic.Rule>): ChatRulesLogic.Alert? {
        val first = matched.firstOrNull()
        if (first == null) {
            notified = null
            return null
        }
        val sound = ChatRulesLogic.AlertSound.NOTIFICATION.takeIf { matched.any { it.source.sound } }
        val alert = ChatRulesLogic.Alert(first.text, popup = null, sound)
        notified = NotifiedLine(stripFormatting(line), alert)
        return alert
    }

    fun shown(clean: String, mention: Mention, outputs: ChatRulesLogic.MentionOutputs): ChatRulesLogic.Alert? {
        val alreadyGiven = notified?.takeIf { it.clean == clean }?.alert
        if (alreadyGiven != null) notified = null
        val popup = mention.takeIf { outputs.popup && alreadyGiven == null }
        val sound = ChatRulesLogic.AlertSound.MENTION.takeIf { outputs.sound && alreadyGiven?.sound == null }
        if (popup == null && sound == null) return null
        return ChatRulesLogic.Alert(title = null, popup, sound)
    }
}

internal data class Mention(val sender: String, val snippet: String, val ranges: List<IntRange>, val fromOthers: Boolean = true)

internal class MentionMatcher {
    private var playerName = ""
    private var username: Regex? = null
    private var wordSetting = ""
    private var words: Regex? = null

    fun match(line: String, ownName: String, matchName: Boolean, wordText: String): Mention? {
        val clean = stripFormatting(line)
        val chat = playerChat.find(clean)
        val sender = chat?.groupValues?.get(1).orEmpty()
        val body = chat?.groups?.get(2)
        val text = body?.value ?: clean
        val ranges = buildList {
            if (matchName && body != null) nameRegex(ownName)?.findAll(text)?.forEach { add(it.range) }
            wordRegex(wordText)?.findAll(text)?.forEach { add(it.range) }
        }.sortedBy { it.first }
        if (ranges.isEmpty()) return null
        val offset = body?.range?.first ?: 0
        return Mention(
            sender, snippet(text, ranges.first().first), ranges.map { it.shift(offset) },
            fromOthers = body != null && !sender.equals(ownName, ignoreCase = true),
        )
    }

    private fun nameRegex(ownName: String): Regex? {
        if (ownName != playerName) {
            playerName = ownName
            username = ownName.takeIf(String::isNotEmpty)?.let {
                Regex("""(?<!\w)${Regex.escape(it)}(?!\w)""", RegexOption.IGNORE_CASE)
            }
        }
        return username
    }

    private fun wordRegex(wordText: String): Regex? {
        if (wordText != wordSetting) {
            wordSetting = wordText
            val list = wordText.split(',').map(String::trim).filter(String::isNotEmpty)
            words = list.takeIf(List<String>::isNotEmpty)?.let { entries ->
                Regex(entries.joinToString("|") { Regex.escape(it) }, RegexOption.IGNORE_CASE)
            }
        }
        return words
    }

    private fun snippet(body: String, firstMatch: Int): String {
        val start = (firstMatch - SNIPPET_LENGTH / 2).coerceIn(0, (body.length - SNIPPET_LENGTH).coerceAtLeast(0))
        val end = minOf(start + SNIPPET_LENGTH, body.length)
        return (if (start > 0) "…" else "") + body.substring(start, end) + (if (end < body.length) "…" else "")
    }

    private fun IntRange.shift(offset: Int): IntRange = (first + offset)..(last + offset)

    private companion object {
        val playerChat = Regex(
            """^\s*(?:(?:Party|Guild|Co-op|Officer|All) > |From )?(?:\[\d+]\s+)?(?:[^\w\s\[]{1,2}\s+)?(?:\[[^]]+]\s*)?(\w{1,16})(?:\s+[^\w\s:\[]{1,2})?(?:\s+\[[^]]+])?:\s*(.+?)\s*$""",
        )
        const val SNIPPET_LENGTH = 80
    }
}

internal object TextReplacerLogic {
    data class Replacement(val from: String, val to: String)

    data class Parsed(val source: String, val replacements: List<Replacement>)

    fun parse(setting: String): List<Replacement> = setting.split(',').mapNotNull { entry ->
        val separator = entry.indexOf('=')
        if (separator < 0) return@mapNotNull null
        val from = entry.substring(0, separator).trim()
        val to = entry.substring(separator + 1).trim()
        Replacement(from, to).takeIf { from.isNotEmpty() && from != to }
    }

    fun replace(text: String, replacements: List<Replacement>): String {
        var result = text
        for (replacement in replacements) {
            if (result.contains(replacement.from)) result = result.replace(replacement.from, replacement.to)
        }
        return result
    }
}
