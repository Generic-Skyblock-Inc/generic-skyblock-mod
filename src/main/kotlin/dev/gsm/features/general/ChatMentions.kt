package dev.gsm.features.general

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents

@GsmFeature
internal object ChatMentions : Feature(
    "chat_mentions", "Chat Mentions", "highlight your name or other words in chat", Category.CHAT, defaultEnabled = true,
) {
    private val ownName = toggle("own_name", "your name", true)
    private val words = text("words", "other words").describedAs("comma separated")
    private val highlight = toggle("highlight", "highlight", true)
    private val highlightColor = color("highlight_color", "highlight color", 0xFFFFAA00.toInt())
    private val sound = toggle("sound", "mention sound")
    private val toast = toggle("toast", "mention popup")
    private val matcher = MentionMatcher()

    fun onMessage(plain: String): List<IntRange> {
        if (!enabled || !ownName.value && words.value.isBlank()) return emptyList()
        val name = Minecraft.getInstance().player?.gameProfile?.name ?: return emptyList()
        val mention = matcher.match(plain, name, ownName.value, words.value) ?: return emptyList()
        if (sound.value && PopupAlerts.enabled && PopupAlerts.soundEnabled.value) {
            val volume = PopupAlerts.soundVolume.value.toFloat()
            if (volume > 0f) ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, volume = volume, pitch = 1f)
        }
        if (toast.value) PopupManager.toast("chat mention", "${mention.sender}: ${mention.snippet}")
        return if (highlight.value) mention.ranges else emptyList()
    }

    fun highlight(line: StyledLine, ranges: List<IntRange>) {
        val color = highlightColor.value and RGB_MASK
        for (range in ranges) line.restyle(range) { it.withColor(color) }
    }

    private const val RGB_MASK = 0xFFFFFF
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
