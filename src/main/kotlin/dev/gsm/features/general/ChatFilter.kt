package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.util.stripFormatting

internal object ChatFilter : Feature(
    "chat_filter", "Chat Filter", "hides selected skyblock messages", Category.CHAT,
) {
    private val hide = multiSelect("hide", "Hide messages", ChatSpam.entries.map(ChatSpam::label),
        ChatSpam.entries.mapTo(mutableSetOf(), ChatSpam::label))

    init {
        GsmMod.events.subscribe<ChatReceiveCheck>(enabledCheck = { enabled || ChatUtils.usesSpamFilter }) { event ->
            if (event.message.actionbar) return@subscribe
            val spam = classifyChatSpam(event.message.plain) ?: return@subscribe
            if ((enabled && spam.label in hide.value) || ChatUtils.hidesSpam(spam)) event.hide()
        }
    }
}

internal enum class ChatSpam(val label: String) {
    ABILITY("Ability cooldowns"), WATCHDOG("Watchdog"), TIPS("Tips"),
    AUTOPET("Autopet"), EMPTY("Empty lines"), COMBO("Kill combos"),
}

private val cooldown = Regex("""(?:This ability is on cooldown(?: for \d+(?:\.\d+)?s)?[.!]|No more charges, next one in [\d.]+s!|Please wait [\d.]+ seconds? (?:before using this ability again|to use this ability)!?|You can(?:not|'t) use this ability for [\d.]+s!?)""")
private val autopet = Regex("""Autopet equipped your \[Lvl \d+] .+! VIEW RULE""")
private val tip = Regex("""You tipped \d+ players? in \d+(?: different)? games?!""")
private val combo = Regex("""\+[\d,]+ Kill Combo(?: \+[\d,]+(?:% . Magic Find| coins per kill|\s?[☯\p{Co}] Combat Wisdom))?|(?:Your Kill Combo has expired! You reached a )?[\d,]+ Kill Combo!""")
private val watchdog = Regex("""\[WATCHDOG ANNOUNCEMENT](?:\s.*)?|Watchdog has banned [\d,]+ players? in the last \d+ days?\.|Staff have banned an additional [\d,]+ in the last \d+ days?\.|Blacklisted modifications are a bannable offense!""")

internal fun classifyChatSpam(raw: String): ChatSpam? {
    val line = stripFormatting(raw).trim()
    return when {
        line.isEmpty() -> ChatSpam.EMPTY
        cooldown.matches(line) -> ChatSpam.ABILITY
        autopet.matches(line) -> ChatSpam.AUTOPET
        tip.matches(line) -> ChatSpam.TIPS
        combo.matches(line) -> ChatSpam.COMBO
        watchdog.matches(line) -> ChatSpam.WATCHDOG
        else -> null
    }
}
