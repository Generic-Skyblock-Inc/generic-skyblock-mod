package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.config.Setting
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ClientFeedback
import dev.gsm.util.DeadlineRegex
import dev.gsm.util.TimedMatch
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import java.util.regex.PatternSyntaxException

@GsmFeature
internal object ChatRules : Feature(
    "chat_rules", "Chat Rules", "hides, replaces or alerts on messages that match your rules", Category.CHAT,
) {
    private const val CUSTOM_RULES = 3
    private const val NOTIFICATIONS = 3

    private val builtIn = multiSelect("built_in", "built-in filters", ChatRulesLogic.BuiltIn.entries.map { it.label },
        ChatRulesLogic.BuiltIn.entries.mapTo(mutableSetOf()) { it.label })
        .describedAs("public player chat only")
    private val builtInHubOnly = toggle("built_in_hub_only", "built-in filters only in the hub", true)
    private val customRules = (1..CUSTOM_RULES).map { number ->
        group("rule $number") {
            text("rule_${number}_pattern", "regex pattern") to
                text("rule_${number}_replacement", "replacement").describedAs("blank hides the message, & for colors")
        }
    }
    private val notificationSlots = (1..NOTIFICATIONS).map { number ->
        group("notification $number") {
            NotificationSlot(
                text("notify_${number}_pattern", "match text"),
                toggle("notify_${number}_regex", "regex"),
                text("notify_${number}_title", "title").describedAs("blank shows the match text, & for colors"),
                toggle("notify_${number}_sound", "sound", true),
            )
        }
    }
    private var compiledFrom: List<Pair<String, String>>? = null
    private var notificationsFrom: List<ChatRulesLogic.NotificationInput>? = null
    private var notifications = emptyList<ChatRulesLogic.Notification>()
    private var compiled = emptyList<ChatRulesLogic.Rule>()
    private var replaying = false

    private class NotificationSlot(
        val pattern: Setting<String>, val regex: Setting<Boolean>, val title: Setting<String>, val sound: Setting<Boolean>,
    ) {
        fun input() = ChatRulesLogic.NotificationInput(pattern.value, regex.value, title.value, sound.value)
    }

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (replaying || event.actionbar) return@listen
            val outcome = ChatRulesLogic.notify(event.plain, notifications())
            disableSlowNotifications(outcome.timedOut)
            val first = outcome.matched.firstOrNull() ?: return@listen
            ClientFeedback.sendTitle(first.title, stay = 40)
            if (outcome.matched.any { it.sound }) ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), volume = 1f, pitch = 1.2f)
        }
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
                ClientFeedback.sendClientMessage("invalid pattern in chat rule ${index + 1}: ${error.description}")
                null
            }
        }
        return compiled
    }

    private fun notifications(): List<ChatRulesLogic.Notification> {
        val current = notificationSlots.map(NotificationSlot::input)
        if (current == notificationsFrom) return notifications
        notificationsFrom = current
        notifications = current.mapIndexedNotNull { index, input ->
            try {
                ChatRulesLogic.compileNotification(input)
            } catch (error: PatternSyntaxException) {
                ClientFeedback.sendClientMessage("notification ${index + 1} has an invalid pattern: ${error.description}")
                null
            }
        }
        return notifications
    }

    private fun disableSlowNotifications(slow: List<ChatRulesLogic.Notification>) {
        if (slow.isEmpty()) return
        notifications = notifications - slow.toSet()
        for (notification in slow) {
            ClientFeedback.sendClientMessage("paused notification /${notification.pattern.pattern}/ until edited")
        }
    }

    private fun disableSlowRules(slow: List<ChatRulesLogic.Rule>) {
        if (slow.isEmpty()) return
        compiled = compiled - slow.toSet()
        for (rule in slow) {
            ClientFeedback.sendClientMessage("paused chat rule /${rule.pattern.pattern}/ until edited")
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

    data class NotificationInput(val pattern: String, val regex: Boolean, val title: String, val sound: Boolean)

    data class Notification(val pattern: Regex, val title: String, val sound: Boolean)

    data class NotificationOutcome(val matched: List<Notification>, val timedOut: List<Notification>)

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
            when (match(rule.pattern, clean)) {
                TimedMatch.MATCHED -> return Outcome(rule.replacement?.let(Action::Replace) ?: Action.Hide, timedOut)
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

    private fun match(pattern: Regex, text: String): TimedMatch = try {
        DeadlineRegex.containsMatchIn(pattern, text, MATCH_TIMEOUT_NANOS)
    } catch (_: StackOverflowError) {
        TimedMatch.TIMED_OUT
    }
}
