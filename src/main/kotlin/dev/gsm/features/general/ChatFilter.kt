package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.stripFormatting

@GsmFeature
internal object ChatFilter : Feature(
    "chat_filter", "Chat Filter", "hide selected skyblock messages", Category.CHAT,
) {
    private val hide = multiSelect("hide", "Hide Messages", ChatSpam.entries.map(ChatSpam::label),
        ChatSpam.entries.filter(ChatSpam::hiddenByDefault).mapTo(mutableSetOf(), ChatSpam::label))

    init {
        GsmMod.events.subscribe<ChatReceiveCheck>(enabledCheck = { enabled || ChatUtils.usesSpamFilter }) { event ->
            if (event.message.actionbar) return@subscribe
            val spam = classifyChatSpam(event.message.plain) ?: return@subscribe
            val hidden = if (enabled) spam.label in hide.value else ChatUtils.hidesSpam(spam)
            if (hidden) event.hide()
        }
    }
}

internal enum class ChatSpam(val label: String, val hiddenByDefault: Boolean = true) {
    ABILITY("Ability cooldowns"), WATCHDOG("Watchdog"), TIPS("Tips"),
    AUTOPET("Autopet"), EMPTY("Empty lines"), COMBO("Kill combos"),
    BLOCKED_TELEPORT("blocks in the way", false), HEALING("heals", false), ABILITY_DAMAGE("ability hit counts", false),
    TELEPORT_PAD("teleport pads", false), DAILY_BUFFS("sky mall, lottery and beekeeper", false),
    SHOW_OFF("show off", false), PROFILE("profile and welcome", false), WARPING("warping", false),
    GUILD_EXP("guild exp", false), STASH("stash", false), DEATHS("deaths", false), SACKS("sack changes", false),
}

private val cooldown = Regex("""(?:This ability is on cooldown(?: for \d+(?:\.\d+)?s)?[.!]|No more charges, next one in [\d.]+s!|Please wait [\d.]+ seconds? (?:before using this ability again|to use this ability)!?|You can(?:not|'t) use this ability for [\d.]+s!?)""")
private val autopet = Regex("""Autopet equipped your \[Lvl \d+] .+! VIEW RULE(?: \(\d+\))?""")
private val tip = Regex("""You tipped \d+ players? in \d+(?: different)? games?!""")
private val combo = Regex("""\+[\d,]+ Kill Combo(?: \+[\d,]+(?:% . Magic Find| coins per kill|\s?[☯\p{Co}] Combat Wisdom))?|(?:Your Kill Combo has expired! You reached a )?[\d,]+ Kill Combo!""")
private val watchdog = Regex("""\[WATCHDOG ANNOUNCEMENT](?:\s.*)?|Watchdog has banned [\d,]+ players? in the last \d+ days?\.|Staff have banned an additional [\d,]+ in the last \d+ days?\.|Blacklisted modifications are a bannable offense!""")

private val blockedTeleport = Regex("""There are blocks in the way!""")
private val heal = Regex("""You healed yourself for [\d,.]+ health!|\w{1,16} healed you for [\d,.]+ health!""")
private val abilityDamage = Regex("""Your [A-Z][\w' ]+ hit [\d,]+ enem(?:y|ies) for [\d,.]+ damage\.""")
private val teleportPad = Regex("""Warped from the .+ Teleport Pad to the .+ Teleport Pad!|This Teleport Pad does not have a destination set!""")
private val dailyBuff = Regex("""New day! Your (?:Sky Mall|Lottery|Beekeeper) buff changed!|New buff: .+|You can disable this messaging by toggling (?:Sky Mall|Lottery|BeeKeeper) in your /hot[mf]!""")
private val showOff = Regex("""(?:\[\d+]\s+)?(?:[^\w\s\[]\s+)?(?:\[[A-Z+]+]\s+)?\w{1,16}(?: [^\w\s\[\]]+)* (?:is holding|is wearing|is friends with a|has) \[.+]""")
private val profile = Regex("""You are playing on profile: .+|Profile ID: [0-9a-f-]+|Your profile was changed to: .+|Welcome to Hypixel SkyBlock!""")
private val warping = Regex("""Sending to server \S+\.\.\.|Warping(?: you to your SkyBlock island)?\.\.\.|Request join for .+""")
private val guildExp = Regex("""You earned [\d,]+ GEXP(?: \+ [\d,]+ Event EXP)? from playing SkyBlock!""")
private const val STASH_PART = """(?:You have [\d,]+ (?:items?|materials?) stashed away!|\(This totals [\d,]+ types? of (?:items?|materials?) stashed!\)|>>> CLICK HERE to pick (?:it|them) up! <<<)"""
private val stash = Regex("""$STASH_PART(?:\s+$STASH_PART)*+""")
private val death = Regex("""☠ .+""")
private val sacks = Regex("""\[Sacks] [+-][\d,]+ items?(?:, -[\d,]+ items?)?\. \(Last \d+s\.\)""")

internal fun classifyChatSpam(raw: String): ChatSpam? {
    val line = stripFormatting(raw).trim()
    return when {
        line.isEmpty() -> ChatSpam.EMPTY
        cooldown.matches(line) -> ChatSpam.ABILITY
        autopet.matches(line) -> ChatSpam.AUTOPET
        tip.matches(line) -> ChatSpam.TIPS
        combo.matches(line) -> ChatSpam.COMBO
        watchdog.matches(line) -> ChatSpam.WATCHDOG
        blockedTeleport.matches(line) -> ChatSpam.BLOCKED_TELEPORT
        heal.matches(line) -> ChatSpam.HEALING
        abilityDamage.matches(line) -> ChatSpam.ABILITY_DAMAGE
        teleportPad.matches(line) -> ChatSpam.TELEPORT_PAD
        dailyBuff.matches(line) -> ChatSpam.DAILY_BUFFS
        showOff.matches(line) -> ChatSpam.SHOW_OFF
        profile.matches(line) -> ChatSpam.PROFILE
        warping.matches(line) -> ChatSpam.WARPING
        guildExp.matches(line) -> ChatSpam.GUILD_EXP
        stash.matches(line) -> ChatSpam.STASH
        death.matches(line) -> ChatSpam.DEATHS
        sacks.matches(line) -> ChatSpam.SACKS
        else -> null
    }
}
