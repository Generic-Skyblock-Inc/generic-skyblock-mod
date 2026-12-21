package dev.gsm.features.chat

import dev.gsm.GsmMod
import dev.gsm.core.config.Setting
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.settings.PopupAlerts
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.sounds.SoundEvents
import java.util.regex.PatternSyntaxException

@GsmFeature
internal object ChatRules : Feature(
    "chat_ruleset", "Chat Rules", "highlight, alert on, hide or replace text you choose", Category.CHAT, defaultEnabled = true,
) {
    private const val MESSAGE_RULES = 3
    private const val NOTIFICATIONS = 3
    private const val RGB_MASK = 0xFFFFFF

    private val mentions = toggle("mentions", "Mentions", true).describedAs("highlight your name or other words in chat")
    private val notificationsOn = toggle("notifications", "Notifications").describedAs("title and sound when a message matches")
    private val messageRulesOn = toggle("message_rules", "Message Rules").describedAs("hide or rewrite messages that match")
    private val replaceText = toggle("replace_text", "Replace Text").describedAs("swap words in chat and other text")

    private val ownName = group("Mentions") { toggle("own_name", "Your Name", true) { mentions.value } }
    private val words = group("Mentions") { text("words", "Other Words") { mentions.value }.describedAs("comma separated") }
    private val highlight = group("Mentions") { toggle("highlight", "Highlight", true) { mentions.value } }
    private val highlightColor = group("Mentions") {
        color("highlight_color", "Highlight Color", 0xFFFFAA00.toInt(), visibleWhen = { mentions.value && highlight.value })
    }
    private val mentionSound = group("Mentions") { toggle("sound", "Mention Sound") { mentions.value } }
    private val mentionPopup = group("Mentions") { toggle("toast", "Mention Popup") { mentions.value } }
    private val notificationSlots = (1..NOTIFICATIONS).map { number ->
        group("Notification $number") {
            NotificationSlot(
                text("notify_${number}_pattern", "Match Text") { notificationsOn.value },
                toggle("notify_${number}_regex", "Regex") { notificationsOn.value },
                text("notify_${number}_title", "Title") { notificationsOn.value }
                    .describedAs("blank shows the match text, & for colors"),
                toggle("notify_${number}_sound", "Sound", true) { notificationsOn.value },
            )
        }
    }
    private val messageRules = (1..MESSAGE_RULES).map { number ->
        group("Message Rule $number") {
            text("rule_${number}_pattern", "Regex Pattern") { messageRulesOn.value } to
                text("rule_${number}_replacement", "Replacement") { messageRulesOn.value }
                    .describedAs("blank hides the message, & for colors, $1 for groups")
        }
    }
    private val replacements = group("Replace Text") {
        text("replacements", "Replacements") { replaceText.value }.describedAs("old=new, comma separated")
    }

    private val matcher = MentionMatcher()
    private val alerts = ChatAlerts()
    private var compiledFrom: List<Pair<String, String>>? = null
    private var compiled = emptyList<ChatRulesLogic.Rule>()
    private var notificationsFrom: List<ChatRulesLogic.NotificationInput>? = null
    private var notifications = emptyList<ChatRulesLogic.Notification>()
    private var replaying = false

    @Volatile
    private var parsed = TextReplacerLogic.Parsed("", emptyList())

    private class NotificationSlot(
        val pattern: Setting<String>, val regex: Setting<Boolean>, val title: Setting<String>, val sound: Setting<Boolean>,
    ) {
        fun input() = ChatRulesLogic.NotificationInput(pattern.value, regex.value, title.value, sound.value)
    }

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (replaying || event.actionbar) return@listen
            val matched = if (notificationsOn.value) matchedNotifications(event.plain) else emptyList()
            alerts.received(event.plain, matched)?.let(::give)
        }
        listen<ChatReceiveCheck>(GsmMod.events) { event ->
            if (replaying || !messageRulesOn.value || event.message.actionbar) return@listen
            val line = event.message.plain
            if (ChatFilter.hidesPublicChatSpam(line)) return@listen
            val outcome = ChatRulesLogic.apply(line, rules())
            pauseSlowRules(outcome.timedOut)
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

    fun mention(clean: String): List<IntRange> {
        if (!enabled || !mentions.value || !ownName.value && words.value.isBlank()) return emptyList()
        val name = Minecraft.getInstance().player?.gameProfile?.name ?: return emptyList()
        val mention = matcher.match(clean, name, ownName.value, words.value) ?: return emptyList()
        val outputs = ChatRulesLogic.MentionOutputs(mentionSound.value, mentionPopup.value)
        alerts.shown(clean, mention, outputs)?.let(::give)
        return if (highlight.value) mention.ranges else emptyList()
    }

    fun highlight(line: StyledLine, ranges: List<IntRange>) {
        val color = highlightColor.value and RGB_MASK
        for (range in ranges) line.restyle(range) { it.withColor(color) }
    }

    @JvmStatic
    fun replaceDrawnText(text: String): String {
        if (!enabled || !replaceText.value || text.isEmpty()) return text
        return TextReplacerLogic.replace(text, replacements())
    }

    private fun give(alert: ChatRulesLogic.Alert) {
        alert.title?.let { title ->
            if ('§' in title) ClientFeedback.sendTitle(title, stay = 40)
            else ClientFeedback.sendTitle(title, "", ChatFormatting.GOLD, stay = 40)
        }
        alert.popup?.let { PopupManager.toast("chat mention", "${it.sender}: ${it.snippet}") }
        when (alert.sound) {
            ChatRulesLogic.AlertSound.NOTIFICATION ->
                ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), volume = 1f, pitch = 1.2f)
            ChatRulesLogic.AlertSound.MENTION -> playMentionSound()
            null -> Unit
        }
    }

    private fun playMentionSound() {
        if (!PopupAlerts.enabled || !PopupAlerts.soundEnabled.value) return
        val volume = PopupAlerts.soundVolume.value.toFloat()
        if (volume > 0f) ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, volume = volume, pitch = 1f)
    }

    private fun rules(): List<ChatRulesLogic.Rule> {
        val current = messageRules.map { (pattern, replacement) -> pattern.value to replacement.value }
        if (current == compiledFrom) return compiled
        compiledFrom = current
        compiled = current.mapIndexedNotNull { index, (pattern, replacement) ->
            try {
                ChatRulesLogic.compile(pattern, replacement)
            } catch (error: PatternSyntaxException) {
                ClientFeedback.sendClientError("invalid pattern in message rule ${index + 1}: ${error.description}")
                null
            }
        }
        return compiled
    }

    private fun matchedNotifications(line: String): List<ChatRulesLogic.Notification> {
        val outcome = ChatRulesLogic.notify(line, notifications())
        pauseSlowNotifications(outcome.timedOut)
        return outcome.matched
    }

    private fun notifications(): List<ChatRulesLogic.Notification> {
        val current = notificationSlots.map(NotificationSlot::input)
        if (current == notificationsFrom) return notifications
        notificationsFrom = current
        notifications = current.mapIndexedNotNull { index, input ->
            try {
                ChatRulesLogic.compileNotification(input)
            } catch (error: PatternSyntaxException) {
                ClientFeedback.sendClientError("notification ${index + 1} has an invalid pattern: ${error.description}")
                null
            }
        }
        return notifications
    }

    private fun replacements(): List<TextReplacerLogic.Replacement> {
        val setting = replacements.value
        val cached = parsed
        if (cached.source == setting) return cached.replacements
        return TextReplacerLogic.Parsed(setting, TextReplacerLogic.parse(setting)).also { parsed = it }.replacements
    }

    private fun pauseSlowNotifications(slow: List<ChatRulesLogic.Notification>) {
        if (slow.isEmpty()) return
        notifications = notifications - slow.toSet()
        for (notification in slow) {
            ClientFeedback.sendClientError("paused notification /${notification.pattern.pattern}/ until edited")
        }
    }

    private fun pauseSlowRules(slow: List<ChatRulesLogic.Rule>) {
        if (slow.isEmpty()) return
        compiled = compiled - slow.toSet()
        for (rule in slow) {
            ClientFeedback.sendClientError("paused message rule /${rule.pattern.pattern}/ until edited")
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
