package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents
import net.minecraft.client.Minecraft

@GsmFeature
internal object ChatUtils : Feature(
    "chat_utils", "Chat Utilities", "auto gg, message stacking, emotes and party tools", Category.CHAT, defaultEnabled = true,
) {
    private val autoGg = group("Party") { toggle("auto_gg", "Auto GG") }
    private val compactDuplicates = group("Chat Filters") { toggle("compact_duplicates", "Compact Duplicate Messages") }
    private val stackDuplicates = group("Chat Filters") {
        toggle("stack_duplicates", "Stack Repeats with a Count") { compactDuplicates.value }
    }
    private val hideJoinLeaveSpam = group("Chat Filters") { toggle("hide_join_leave_spam", "Hide Join and Leave Messages") }
    private val hideEmptyLines = group("When Chat Filter Is Off") { toggle("hide_empty_lines", "Hide Empty Lines") }
    private val hideWatchdog = group("When Chat Filter Is Off") { toggle("hide_watchdog", "Hide Watchdog Messages") }
    private val hideTips = group("When Chat Filter Is Off") { toggle("hide_tips", "Hide Tip Messages") }
    private val emotes = group("Sending") {
        toggle("emote_shortcuts", "Emote Shortcuts").describedAs(":yes: :star: :shrug: and the other mvp++ emotes")
    }
    private val ggCooldown = ChatCooldown()
    private val duplicates = ChatDuplicateFilter()
    private var sentGgInWorld = false

    val stacksDuplicates: Boolean
        get() = enabled && compactDuplicates.value && stackDuplicates.value

    val usesSpamFilter: Boolean
        get() = enabled && (hideEmptyLines.value || hideWatchdog.value || hideTips.value)

    fun hidesSpam(spam: ChatSpam): Boolean = enabled && when (spam) {
        ChatSpam.EMPTY -> hideEmptyLines.value
        ChatSpam.WATCHDOG -> hideWatchdog.value
        ChatSpam.TIPS -> hideTips.value
        else -> false
    }

    init {
        ClientSendMessageEvents.MODIFY_CHAT.register { message -> if (enabled && emotes.value) ChatEmotes.replace(message) else message }
        ClientSendMessageEvents.MODIFY_COMMAND.register { command ->
            if (enabled && emotes.value) ChatEmotes.replaceInCommand(command) else command
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            sentGgInWorld = false
            duplicates.reset()
        }
        GsmMod.events.subscribe<ServerDisconnectEvent> { reset() }
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            if (autoGg.value && !sentGgInWorld && ChatUtilsParser.isRunEnd(event.plain)) {
                val connection = Minecraft.getInstance().connection ?: return@listen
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
            val duplicate = if (compactDuplicates.value && !stackDuplicates.value) duplicates.shouldHide(line, nowMs()) else {
                duplicates.reset()
                false
            }
            if (hidden || duplicate) event.hide()
        }
    }

    override fun onDisable() = reset()

    private fun reset() {
        ggCooldown.reset()
        duplicates.reset()
        sentGgInWorld = false
    }
}

internal object ChatUtilsParser {
    private val joinLeave = Regex("""(?:Friend|Guild) > (?:\[[^]]+]\s*)?\w{1,16} (?:joined|left)\.""")
    private const val KUUDRA_END = "[NPC] Elle: Good job everyone. A hard fought battle come to an end. Let's get out of here before we run into any more trouble!"

    fun isJoinLeave(line: String): Boolean = joinLeave.matches(stripFormatting(line).trim())

    fun isRunEnd(line: String): Boolean {
        val clean = stripFormatting(line).trim().replace('’', '\'')
        return clean == "> EXTRA STATS <" || clean == KUUDRA_END
    }
}

internal object ChatEmotes {
    private val emotes = mapOf(
        ":star:" to "✮", ":yes:" to "✔", ":no:" to "✖", ":java:" to "☕", ":arrow:" to "➜",
        ":shrug:" to "¯\\_(ツ)_/¯", ":tableflip:" to "(╯°□°）╯︵ ┻━┻", ":totem:" to "☉_☉", ":typing:" to "✎...",
        ":maths:" to "√(π+x)=L", ":snail:" to "@'-'", ":thinking:" to "(0.o?)", ":gimme:" to "༼つ◕_◕༽つ",
        ":wizard:" to "('-')⊃━☆ﾟ.*･｡ﾟ", ":pvp:" to "⚔", ":peace:" to "✌", ":puffer:" to "<('O')>",
        ":yey:" to "ヽ (◕◡◕) ﾉ", ":cat:" to "= ＾● ⋏ ●＾ =", ":dab:" to "<o/", ":dj:" to "ヽ(⌐■_■)ノ♬",
        ":snow:" to "☃", ":sloth:" to "(・⊝・)", ":cute:" to "(✿◠‿◠)", ":dog:" to "(ᵔᴥᵔ)", ":skull:" to "☠",
    )
    private val token = Regex(emotes.keys.joinToString("|", transform = Regex::escape))
    private val chatCommands = setOf("pc", "gc", "ac", "cc", "oc", "msg", "w", "tell", "r", "reply")

    fun replace(message: String): String = token.replace(message) { emotes.getValue(it.value) }

    fun replaceInCommand(command: String): String {
        val name = command.substringBefore(' ')
        if (name.lowercase() !in chatCommands || ' ' !in command) return command
        return name + " " + replace(command.substringAfter(' '))
    }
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
