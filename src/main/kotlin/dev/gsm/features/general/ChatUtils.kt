package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.ui.popup.PopupManager
import dev.gsm.util.ClientFeedback
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.sounds.SoundEvents

internal object ChatUtils : Feature(
    "chat_utils", "Chat Utilities", "small chat helpers", Category.CHAT, defaultEnabled = true,
) {
    private val alertOnIgn = group("Alerts") { toggle("alert_on_ign", "Alert on username", true) }
    private val keywords = group("Alerts") { text("keywords", "Keywords (comma separated)") }
    private val autoAcceptParty = group("Party") { toggle("auto_accept_party", "Auto-accept party invites") }
    private val partyWhitelist = group("Party") { text("party_whitelist", "Party invite whitelist (comma separated)") }
    private val autoGg = group("Party") { toggle("auto_gg", "Auto-GG") }
    private val compactDuplicates = group("Chat filters") { toggle("compact_duplicates", "Compact duplicate messages") }
    private val hideEmptyLines = group("Chat filters") { toggle("hide_empty_lines", "Hide empty lines") }
    private val hideJoinLeaveSpam = group("Chat filters") { toggle("hide_join_leave_spam", "Hide join and leave messages") }
    private val hideWatchdog = group("Chat filters") { toggle("hide_watchdog", "Hide Watchdog messages") }
    private val hideTips = group("Chat filters") { toggle("hide_tips", "Hide tip messages") }
    private val ggCooldown = ChatCooldown()
    private val duplicates = ChatDuplicateFilter()
    private val mentions = ChatUtilsParser.MentionMatcher()
    private var sentGgInWorld = false

    val usesSpamFilter: Boolean
        get() = enabled && (hideEmptyLines.value || hideWatchdog.value || hideTips.value)

    fun hidesSpam(spam: ChatSpam): Boolean = enabled && when (spam) {
        ChatSpam.EMPTY -> hideEmptyLines.value
        ChatSpam.WATCHDOG -> hideWatchdog.value
        ChatSpam.TIPS -> hideTips.value
        else -> false
    }

    init {
        GsmMod.events.subscribe<WorldChangeEvent> {
            sentGgInWorld = false
            duplicates.reset()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            val client = Minecraft.getInstance()
            val player = client.player ?: return@listen
            if (alertOnIgn.value || keywords.value.isNotBlank()) {
                val mention = mentions.match(event.plain, player.gameProfile.name, alertOnIgn.value, keywords.value)
                if (mention != null) {
                    PopupManager.toast("Chat Mention", "${mention.sender}: ${mention.body}", sound = SoundEvents.EXPERIENCE_ORB_PICKUP)
                }
            }
            if (autoAcceptParty.value) acceptInvite(event.plain, player.gameProfile.name)
            if (autoGg.value && !sentGgInWorld && ChatUtilsParser.isRunEnd(event.plain)) {
                val connection = client.connection ?: return@listen
                if (ggCooldown.tryAcquire(nowMs(), 10_000)) {
                    connection.sendChat("gg")
                    sentGgInWorld = true
                }
            }
        }
        listen<ChatReceiveCheck>(GsmMod.events) { event ->
            if (event.message.actionbar) return@listen
            val line = event.message.plain
            val hidden = hideJoinLeaveSpam.value && ChatUtilsParser.isJoinLeave(line)
            val duplicate = if (compactDuplicates.value) duplicates.shouldHide(line, nowMs()) else {
                duplicates.reset()
                false
            }
            if (hidden || duplicate) event.hide()
        }
    }

    override fun onDisable() = reset()

    private fun acceptInvite(line: String, ownName: String) {
        val inviter = ChatUtilsParser.partyInviter(line) ?: return
        if (inviter.equals(ownName, ignoreCase = true) || !ChatUtilsParser.inviterAllowed(inviter, partyWhitelist.value)) return
        if (Minecraft.getInstance().connection != null) {
            ClientFeedback.sendServerCommand("party accept $inviter")
            PopupManager.toast("Party Invite Accepted", inviter)
        }
    }

    private fun reset() {
        ggCooldown.reset()
        duplicates.reset()
        sentGgInWorld = false
    }
}

internal object ChatUtilsParser {
    data class Mention(val sender: String, val body: String)

    private val invite = Regex("""(?:\[[^]]+]\s*)?(\w{1,16}) has invited you to join their party!""")
    private val playerChat = Regex(
        """(?:(?:Party|Guild|Co-op|Officer|All) > |From )?(?:\[[^]]+]\s*)*(\w{1,16})(?: [ቾ⚒])?(?: \[[^]]+])?:\s*(.+)""",
    )
    private val joinLeave = Regex("""(?:Friend|Guild) > (?:\[[^]]+]\s*)?\w{1,16} (?:joined|left)\.""")
    private const val KUUDRA_END = "[NPC] Elle: Good job everyone. A hard fought battle come to an end. Let's get out of here before we run into any more trouble!"
    private const val SNIPPET_LENGTH = 80

    fun partyInviter(line: String): String? = invite.matchEntire(stripFormatting(line).trim())?.groupValues?.get(1)

    fun inviterAllowed(inviter: String, whitelist: String): Boolean {
        val allowed = commaSeparated(whitelist)
        return allowed.isEmpty() || allowed.any { it.equals(inviter, ignoreCase = true) }
    }

    fun isJoinLeave(line: String): Boolean = joinLeave.matches(stripFormatting(line).trim())

    fun isRunEnd(line: String): Boolean {
        val clean = stripFormatting(line).trim().replace('’', '\'')
        return clean == "> EXTRA STATS <" || clean == KUUDRA_END
    }

    class MentionMatcher {
        private var playerName = ""
        private var username: Regex? = null
        private var keywordSetting = ""
        private var keywords = emptyList<String>()

        fun match(line: String, ownName: String, alertOnIgn: Boolean, keywordText: String): Mention? {
            val match = playerChat.matchEntire(stripFormatting(line).trim()) ?: return null
            val sender = match.groupValues[1]
            if (sender.equals(ownName, ignoreCase = true)) return null
            if (ownName != playerName) {
                playerName = ownName
                username = ownName.takeIf(String::isNotEmpty)?.let {
                    Regex("""(?<!\w)${Regex.escape(it)}(?!\w)""", RegexOption.IGNORE_CASE)
                }
            }
            if (keywordText != keywordSetting) {
                keywordSetting = keywordText
                keywords = commaSeparated(keywordText)
            }
            val body = match.groupValues[2]
            val keywordIndex = keywords.minOfOrNull { keyword ->
                body.indexOf(keyword, ignoreCase = true).takeIf { it >= 0 } ?: Int.MAX_VALUE
            } ?: Int.MAX_VALUE
            val ignIndex = if (alertOnIgn) username?.find(body)?.range?.first else null
            val firstMatch = minOf(keywordIndex, ignIndex ?: Int.MAX_VALUE)
            if (firstMatch == Int.MAX_VALUE) return null
            val start = (firstMatch - SNIPPET_LENGTH / 2).coerceIn(0, (body.length - SNIPPET_LENGTH).coerceAtLeast(0))
            val end = minOf(start + SNIPPET_LENGTH, body.length)
            val snippet = (if (start > 0) "…" else "") + body.substring(start, end) + (if (end < body.length) "…" else "")
            return Mention(sender, snippet)
        }
    }

    private fun commaSeparated(value: String): List<String> = value.split(',').map(String::trim).filter(String::isNotEmpty)
}

internal class ChatDuplicateFilter {
    private var previousLine: String? = null
    private var previousAt = 0L
    private var visibleCopies = 0

    fun shouldHide(line: String, now: Long): Boolean {
        if (line != previousLine || now - previousAt > 2_000) visibleCopies = 0
        previousLine = line
        previousAt = now
        if (visibleCopies >= 2) return true
        visibleCopies++
        return false
    }

    fun reset() {
        previousLine = null
        visibleCopies = 0
    }
}
