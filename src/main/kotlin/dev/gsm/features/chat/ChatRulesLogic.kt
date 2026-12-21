package dev.gsm.features.chat

import dev.gsm.util.DeadlineRegex
import dev.gsm.util.TimedMatch
import dev.gsm.util.stripFormatting

internal object ChatRulesLogic {
    sealed interface Action {
        data object Hide : Action
        data class Replace(val text: String) : Action
    }

    data class Rule(val pattern: Regex, val replacement: String?)

    data class Outcome(val action: Action?, val timedOut: List<Rule>)

    data class NotificationInput(val pattern: String, val regex: Boolean, val title: String, val sound: Boolean)

    data class Notification(val pattern: Regex, val title: String, val sound: Boolean)

    data class NotificationOutcome(val matched: List<Notification>, val timedOut: List<Notification>)

    enum class AlertSound { NOTIFICATION, MENTION }

    data class MentionOutputs(val sound: Boolean, val popup: Boolean)

    data class Alert(val title: String?, val popup: Mention?, val sound: AlertSound?)

    private const val MAX_MATCH_LENGTH = 1024
    private const val MATCH_TIMEOUT_NANOS = 5_000_000L

    private val colorCode = Regex("""&([0-9a-fk-or])""", RegexOption.IGNORE_CASE)
    private val groupRef = Regex("""\\\$|\$(\d+)""")

    fun compile(pattern: String, replacement: String): Rule? {
        if (pattern.isBlank()) return null
        val text = replacement.trim().takeIf(String::isNotEmpty)?.let { colorCode.replace(it, "§\$1") }
        return Rule(Regex(pattern), text)
    }

    fun apply(line: String, rules: List<Rule>): Outcome {
        val clean = stripFormatting(line).trim().take(MAX_MATCH_LENGTH)
        val timedOut = mutableListOf<Rule>()
        for (rule in rules) {
            when (match(rule.pattern, clean)) {
                TimedMatch.MATCHED -> {
                    val action = rule.replacement?.let { Action.Replace(expandReplacement(rule.pattern, clean, it)) } ?: Action.Hide
                    return Outcome(action, timedOut)
                }
                TimedMatch.NOT_MATCHED -> Unit
                TimedMatch.TIMED_OUT -> timedOut += rule
            }
        }
        return Outcome(null, timedOut)
    }

    fun compileNotification(input: NotificationInput): Notification? {
        val pattern = input.pattern.trim()
        if (pattern.isEmpty()) return null
        val compiled = if (input.regex) Regex(pattern) else Regex(Regex.escape(pattern), RegexOption.IGNORE_CASE)
        val title = input.title.trim().ifEmpty { pattern }
        return Notification(compiled, colorCode.replace(title, "§\$1"), input.sound)
    }

    fun notify(line: String, notifications: List<Notification>): NotificationOutcome {
        if (notifications.isEmpty()) return NotificationOutcome(emptyList(), emptyList())
        val clean = stripFormatting(line).trim().take(MAX_MATCH_LENGTH)
        val matched = mutableListOf<Notification>()
        val timedOut = mutableListOf<Notification>()
        for (notification in notifications) {
            when (match(notification.pattern, clean)) {
                TimedMatch.MATCHED -> matched += notification
                TimedMatch.NOT_MATCHED -> Unit
                TimedMatch.TIMED_OUT -> timedOut += notification
            }
        }
        return NotificationOutcome(matched, timedOut)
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

    fun received(line: String, matched: List<ChatRulesLogic.Notification>): ChatRulesLogic.Alert? {
        val first = matched.firstOrNull()
        if (first == null) {
            notified = null
            return null
        }
        val sound = ChatRulesLogic.AlertSound.NOTIFICATION.takeIf { matched.any(ChatRulesLogic.Notification::sound) }
        val alert = ChatRulesLogic.Alert(first.title, popup = null, sound)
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

internal data class Mention(val sender: String, val snippet: String, val ranges: List<IntRange>)

internal class MentionMatcher {
    private var playerName = ""
    private var username: Regex? = null
    private var wordSetting = ""
    private var words: Regex? = null

    fun match(line: String, ownName: String, matchName: Boolean, wordText: String): Mention? {
        val clean = stripFormatting(line)
        val chat = playerChat.find(clean) ?: return null
        val sender = chat.groupValues[1]
        if (sender.equals(ownName, ignoreCase = true)) return null
        val body = chat.groups[2] ?: return null
        val ranges = buildList {
            if (matchName) nameRegex(ownName)?.findAll(body.value)?.forEach { add(it.range) }
            wordRegex(wordText)?.findAll(body.value)?.forEach { add(it.range) }
        }.sortedBy { it.first }
        if (ranges.isEmpty()) return null
        return Mention(sender, snippet(body.value, ranges.first().first), ranges.map { it.shift(body.range.first) })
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
