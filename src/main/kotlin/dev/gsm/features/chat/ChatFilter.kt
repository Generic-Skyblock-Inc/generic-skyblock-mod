package dev.gsm.features.chat

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatReceiveCheck
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting

@GsmFeature
internal object ChatFilter : Feature(
    "chat_filter", "Chat Filter", "hide selected skyblock messages and repeats", Category.CHAT,
) {
    private val hide = multiSelect("hide", "Hide Messages", ChatSpam.entries.map(ChatSpam::label),
        ChatSpam.entries.filter(ChatSpam::hiddenByDefault).mapTo(mutableSetOf(), ChatSpam::label))
    private val hideJoinLeave = toggle("hide_join_leave_spam", "Hide Join and Leave Messages")
    private val publicChatSpam = group("Public Chat") {
        multiSelect("built_in", "Hide Spam", PublicChatSpam.entries.map(PublicChatSpam::label),
            PublicChatSpam.entries.mapTo(mutableSetOf(), PublicChatSpam::label))
    }
    private val publicChatSpamHubOnly = group("Public Chat") {
        toggle("built_in_hub_only", "Only in the Hub", true) { publicChatSpam.value.isNotEmpty() }
    }
    val hideRepeats = group("Repeats") {
        toggle("compact_duplicates", "Hide Repeated Messages").describedAs("after two copies in a row")
    }
    val stackRepeats = group("Repeats") {
        toggle("stack_duplicates", "Stack Repeats with a Count") { hideRepeats.value }
    }
    private val consecutiveOnly = group("Repeats") {
        toggle("consecutive_only", "Consecutive Only") { hideRepeats.value && stackRepeats.value }
    }.describedAs("only stacks a message right after itself")
    private val duplicates = ChatDuplicateFilter()

    val stacksConsecutiveOnly: Boolean get() = consecutiveOnly.value

    val stacksRepeats: Boolean
        get() = enabled && hideRepeats.value && stackRepeats.value

    init {
        GsmMod.events.subscribe<WorldChangeEvent> { duplicates.reset() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { duplicates.reset() }
        listen<ChatReceiveCheck>(GsmMod.events) { event ->
            if (event.message.actionbar) return@listen
            val line = event.message.plain
            val spam = classifyChatSpam(line)
            val selected = spam != null && spam.label in hide.value ||
                hideJoinLeave.value && isJoinLeaveMessage(line) ||
                hidesPublicChatSpam(line)
            val repeated = hidesRepeat(line)
            if (selected || repeated) event.hide()
        }
    }

    override fun onDisable() = duplicates.reset()

    fun hidesPublicChatSpam(line: String): Boolean {
        if (!enabled) return false
        if (publicChatSpamHubOnly.value && GsmMod.skyBlock.island != SkyBlockIsland.HUB) return false
        return isPublicChatSpam(line, PublicChatSpam.entries.filter { it.label in publicChatSpam.value })
    }

    private fun hidesRepeat(line: String): Boolean {
        if (!hideRepeats.value || stackRepeats.value) {
            duplicates.reset()
            return false
        }
        return duplicates.shouldHide(line, nowMs())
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

internal enum class ChatSpam(val label: String, val hiddenByDefault: Boolean = true) {
    ABILITY("Ability cooldowns"), WATCHDOG("Watchdog"), TIPS("Tips"),
    AUTOPET("Autopet"), EMPTY("Empty lines"), COMBO("Kill combos"),
    BLOCKED_TELEPORT("blocks in the way", false), HEALING("heals", false), ABILITY_DAMAGE("ability hit counts", false),
    TELEPORT_PAD("teleport pads", false), DAILY_BUFFS("sky mall, lottery and beekeeper", false),
    SHOW_OFF("show off", false), PROFILE("profile and welcome", false), WARPING("warping", false),
    GUILD_EXP("guild exp", false), STASH("stash", false), DEATHS("deaths", false), SACKS("sack changes", false),
}

internal enum class PublicChatSpam(val label: String, val pattern: Regex) {
    TRADE_ADS("Trade ads", Regex("""\b(?:selling|buying|wt[sb]|trading)\b|/visit\b|\bvisit me\b|/ah\b|\bmy ah\b|\b(?:/p|party) me\b""", RegexOption.IGNORE_CASE)),
    LOWBALLING("Lowballing", Regex("""\blow ?b(?:all(?:ing|er)?)?\b|\blbing\b""", RegexOption.IGNORE_CASE)),
    GUILD_RECRUITING("Guild recruiting", Regex("""\bguild\b.*\b(?:recruit(?:ing)?|looking for members|apply)\b|\brecruiting\b""", RegexOption.IGNORE_CASE)),
}

private val cooldown = Regex("""(?:Your Pickaxe ability is on cooldown for \d+s\.(?: \(x\d+\))?|This ability is on cooldown(?: for \d+(?:\.\d+)?s)?[.!]|No more charges, next one in [\d.]+s!|Please wait [\d.]+ seconds? (?:before using this ability again|to use this ability)!?|You can(?:not|'t) use this ability for [\d.]+s!?)""")
private val autopet = Regex("""Autopet equipped your \[Lvl \d+] .+! VIEW RULE(?: \(\d+\))?""")
private val tip = Regex("""You tipped \d+ players? in \d+(?: different)? games?!""")
private val combo = Regex("""\+[\d,]+ Kill Combo(?: \+[\d,]+(?:% . Magic Find| coins per kill|\s?[☯\p{Co}] Combat Wisdom))?|(?:Your Kill Combo has expired! You reached a )?[\d,]+ Kill Combo!""")
private val watchdog = Regex("""\[WATCHDOG ANNOUNCEMENT](?:\s.*)?|Watchdog has banned [\d,]+ players? in the last \d+ days?\.|Staff have banned an additional [\d,]+ in the last \d+ days?\.|Blacklisted modifications are a bannable offense!""")

private val blockedTeleport = Regex("""There are blocks in the way!""")
private val heal = Regex("""You healed yourself for [\d,.]+ health!|\w{1,16} healed you for [\d,.]+ health!""")
private val abilityDamage = Regex("""Your [A-Z][\w' ]+ hit [\d,]+ enem(?:y|ies) for [\d,.]+ damage\.""")
private val teleportPad = Regex("""Warped from the .+ Teleport Pad to the .+ Teleport Pad!|This Teleport Pad does not have a destination set!""")
private val dailyBuff = Regex("""New day! Your (?:Sky Mall|Lottery|Beekeeper) buff changed!|New buff: .+|You can disable this messaging by toggling (?:Sky Mall|Lottery|Beekeeper) in your /hot[mf]!""")
private val showOff = Regex("""(?:\[\d+]\s+)?(?:[^\w\s\[]\s+)?(?:\[[A-Z+]+]\s+)?\w{1,16}(?: [^\w\s\[\]]+)* (?:is holding|is wearing|is friends with a|has) \[.+]""")
private val profile = Regex("""You are playing on profile: .+|Profile ID: [0-9a-f-]+|Your profile was changed to: .+|Welcome to Hypixel SkyBlock!""")
private val warping = Regex("""Sending to server \S+\.\.\.|Warping(?: you to your SkyBlock island)?\.\.\.|Request join for .+""")
private val guildExp = Regex("""You earned [\d,]+ GEXP(?: \+ [\d,]+ Event EXP)? from playing SkyBlock!""")
private const val STASH_PART = """(?:You have [\d,]+ (?:items?|materials?) stashed away!|\(This totals [\d,]+ types? of (?:items?|materials?) stashed!\)|>>> CLICK HERE to pick (?:it|them) up! <<<)"""
private val stash = Regex("""$STASH_PART(?:\s+$STASH_PART)*+""")
private val death = Regex("""☠ (?:\w+ (?:was|were|fell|died|burned|fainted|suffocated|froze|underestimated|failed|drowned|disconnected and became a ghost)\b.*|Team Treasurite's .+)""")
private val sacks = Regex("""\[Sacks] [+-][\d,]+ items?(?:, -[\d,]+ items?)?\. \(Last \d+s\.\)""")

private val joinLeave = Regex("""(?:Friend|Guild) > (?:\[[^]]+]\s*)?\w{1,16} (?:joined|left)\.""")
private val publicChat = Regex("""^(?:\[\d+]\s+)?(?:[^\w\s\[]\s+)?(?:\[[A-Z+]+]\s+)?\w{1,16}(?:\s+[^\w\s:]{1,3})?:\s(.+)$""")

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

internal fun isJoinLeaveMessage(line: String): Boolean = joinLeave.matches(stripFormatting(line).trim())

internal fun publicChatBody(line: String): String? {
    val clean = stripFormatting(line).trim()
    if (clean.startsWith("[NPC]")) return null
    return publicChat.matchEntire(clean)?.groupValues?.get(1)
}

internal fun isPublicChatSpam(line: String, active: Collection<PublicChatSpam>): Boolean {
    if (active.isEmpty()) return false
    val body = publicChatBody(line) ?: return false
    return active.any { it.pattern.containsMatchIn(body) }
}
