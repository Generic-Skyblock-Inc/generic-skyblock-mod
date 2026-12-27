package dev.gsm.features.chat

import com.google.common.collect.MapMaker
import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.settings.PopupAlerts
import dev.gsm.ui.popup.PopupManager
import dev.gsm.ui.screen.ChatRulesEditorScreen
import dev.gsm.util.ClientFeedback
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.FormattedText
import net.minecraft.network.chat.Style
import net.minecraft.sounds.SoundEvents
import java.util.Collections
import java.util.Optional
import java.util.regex.PatternSyntaxException

@GsmFeature
internal object ChatRules : Feature(
    "chat_ruleset", "Chat Rules", "highlight, alert on, hide or replace text you choose", Category.CHAT, defaultEnabled = true,
) {
    private const val IMPORTED_SLOTS = 3
    private const val RGB_MASK = 0xFFFFFF
    private const val HIGHLIGHT_WORD = "Word"
    private const val HIGHLIGHT_LINE = "Whole Line"

    private val mentions = toggle("mentions", "Mentions", true).describedAs("highlight your name or other words in chat")
    private val replaceText = toggle("replace_text", "Replace Text").describedAs("swap words in chat and other text")

    private val ownName = group("Mentions") { toggle("own_name", "Your Name", true) { mentions.value } }
    private val words = group("Mentions") { text("words", "Other Words") { mentions.value }.describedAs("comma separated") }
    private val highlight = group("Mentions") { toggle("highlight", "Highlight", true) { mentions.value } }
    private val highlightColor = group("Mentions") {
        color("highlight_color", "Highlight Color", 0xFFFFAA00.toInt(), visibleWhen = { mentions.value && highlight.value })
    }
    private val highlightStyle = group("Mentions") {
        dropdown("highlight_style", "Highlight Style", listOf(HIGHLIGHT_WORD, HIGHLIGHT_LINE), HIGHLIGHT_WORD) { mentions.value && highlight.value }
    }
    private val mentionSound = group("Mentions") { toggle("sound", "Mention Sound") { mentions.value } }
    private val mentionPopup = group("Mentions") { toggle("toast", "Mention Popup") { mentions.value } }
    private val replacements = group("Replace Text") {
        text("replacements", "Replacements") { replaceText.value }.describedAs("old=new, comma separated")
    }

    private val savedRules = hiddenText("rules", "Rules", ChatRuleCodec::requireReadable)
    private val matcher = MentionMatcher()
    private val alerts = ChatAlerts()
    private val tintedLines: MutableSet<Component> = Collections.newSetFromMap(MapMaker().weakKeys().makeMap())
    private var compiledFrom: String? = null
    private var compiled = emptyList<ChatRulesLogic.Rule>()
    private var replaying = false

    @Volatile
    private var parsed = TextReplacerLogic.Parsed("", emptyList())

    internal var rules: List<ChatRule>
        get() = ChatRuleCodec.decode(savedRules.value)
        set(rules) {
            savedRules.value = ChatRuleCodec.encode(rules)
        }

    init {
        action("edit_rules", "Edit Rules") { openEditor() }.describedAs("hide, replace or get alerts for messages")
        importedSlots()
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (replaying || event.actionbar) return@listen
            val outcome = ChatRulesLogic.alerts(event.plain, compiledRules())
            pauseSlowRules(outcome.timedOut)
            alerts.received(event.plain, outcome.matched)?.let(::give)
        }
        listen<ChatReceiveCheck>(GsmMod.events) { event ->
            if (replaying || event.message.actionbar) return@listen
            val line = event.message.plain
            val rules = compiledRules()
            if (rules.isEmpty() || ChatFilter.hidesPublicChatSpam(line)) return@listen
            val outcome = ChatRulesLogic.apply(line, rules)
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
        if (mention.fromOthers) {
            val outputs = ChatRulesLogic.MentionOutputs(mentionSound.value, mentionPopup.value)
            alerts.shown(clean, mention, outputs)?.let(::give)
        }
        return if (highlight.value) mention.ranges else emptyList()
    }

    fun highlight(line: StyledLine, ranges: List<IntRange>) {
        if (highlightStyle.value == HIGHLIGHT_LINE) return
        val color = highlightColor.value and RGB_MASK
        for (range in ranges) line.restyle(range) { it.withColor(color) }
    }

    fun tint(shown: Component) {
        if (highlightStyle.value == HIGHLIGHT_LINE) tintedLines += shown
    }

    @JvmStatic
    fun lineTint(message: Component, alpha: Float): Int {
        if (tintedLines.isEmpty() || !enabled || !mentions.value || !highlight.value || message !in tintedLines) return 0
        return ChatRulesLogic.lineTint(highlightColor.value, alpha)
    }

    @JvmStatic
    fun replaceDrawnText(text: String): String {
        if (!enabled || !replaceText.value || text.isEmpty()) return text
        return TextReplacerLogic.replace(text, replacements())
    }

    @JvmStatic
    fun replacedLine(message: Component): Component {
        if (!enabled || !replaceText.value) return message
        var changed = false
        val replaced = Component.empty()
        message.visit(FormattedText.StyledContentConsumer<Unit> { style, content ->
            val once = replaceDrawnText(content)
            val shown = if (replaceDrawnText(once) == once) once else content
            changed = changed || shown != content
            replaced.append(Component.literal(shown).setStyle(style))
            Optional.empty()
        }, Style.EMPTY)
        return if (changed) replaced else message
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

    private fun compiledRules(): List<ChatRulesLogic.Rule> {
        val saved = savedRules.value
        if (saved == compiledFrom) return compiled
        compiledFrom = saved
        compiled = rules.mapIndexedNotNull { index, rule ->
            try {
                rule.takeIf(ChatRule::enabled)?.let(ChatRulesLogic::compile)
            } catch (error: PatternSyntaxException) {
                ClientFeedback.sendClientError("invalid pattern in chat rule ${index + 1}: ${error.description}")
                null
            }
        }
        return compiled
    }

    private fun replacements(): List<TextReplacerLogic.Replacement> {
        val setting = replacements.value
        val cached = parsed
        if (cached.source == setting) return cached.replacements
        return TextReplacerLogic.Parsed(setting, TextReplacerLogic.parse(setting)).also { parsed = it }.replacements
    }

    private fun pauseSlowRules(slow: List<ChatRulesLogic.Rule>) {
        if (slow.isEmpty()) return
        compiled = compiled - slow.toSet()
        for (rule in slow) {
            ClientFeedback.sendClientError("paused chat rule /${rule.source.match}/ until edited")
        }
    }

    private fun openEditor() {
        val gui = Minecraft.getInstance().gui
        gui.setScreen(ChatRulesEditorScreen(gui.screen()))
    }

    private fun importedSlots() {
        val hidden = { false }
        toggle("notifications", "Notifications", visibleWhen = hidden)
        toggle("message_rules", "Message Rules", visibleWhen = hidden)
        for (number in 1..IMPORTED_SLOTS) {
            text("notify_${number}_pattern", "Notification $number Match Text", visibleWhen = hidden)
            toggle("notify_${number}_regex", "Notification $number Regex", visibleWhen = hidden)
            text("notify_${number}_title", "Notification $number Title", visibleWhen = hidden)
            toggle("notify_${number}_sound", "Notification $number Sound", true, visibleWhen = hidden)
            text("rule_${number}_pattern", "Message Rule $number Regex Pattern", visibleWhen = hidden)
            text("rule_${number}_replacement", "Message Rule $number Replacement", visibleWhen = hidden)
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
