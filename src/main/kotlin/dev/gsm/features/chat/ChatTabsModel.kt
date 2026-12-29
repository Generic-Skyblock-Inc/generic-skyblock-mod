package dev.gsm.features.chat

import dev.gsm.command.ShortcutRegistry
import dev.gsm.core.config.ConfigManager
import dev.gsm.features.combat.SlayerHelpersLogic
import dev.gsm.features.fishing.FishingParsers
import dev.gsm.features.hud.RareDropParser
import dev.gsm.util.DeadlineRegex
import dev.gsm.util.JsonFiles
import dev.gsm.util.TimedMatch
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Path
import java.util.Locale
import java.util.regex.PatternSyntaxException

internal enum class ChatSourceGroup(val label: String) {
    CHANNELS("Channels"),
    DROPS("Drops & Loot"),
    SKYBLOCK("SkyBlock"),
}

@Serializable
internal enum class ChatSource(val label: String, val group: ChatSourceGroup) {
    PARTY("Party", ChatSourceGroup.CHANNELS),
    GUILD("Guild", ChatSourceGroup.CHANNELS),
    OFFICER("Officer", ChatSourceGroup.CHANNELS),
    COOP("Co-op", ChatSourceGroup.CHANNELS),
    PRIVATE("Private", ChatSourceGroup.CHANNELS),
    PUBLIC("Public", ChatSourceGroup.CHANNELS),
    FRIEND_ACTIVITY("Friend Joins", ChatSourceGroup.CHANNELS),

    RARE_DROPS("Mob & Rare Drops", ChatSourceGroup.DROPS),
    LOOT_SHARE("Loot Share", ChatSourceGroup.DROPS),
    FISHING("Fishing", ChatSourceGroup.DROPS),
    SACKS_STASH("Sacks & Stash", ChatSourceGroup.DROPS),

    ECONOMY("Bazaar & AH", ChatSourceGroup.SKYBLOCK),
    SLAYER("Slayer", ChatSourceGroup.SKYBLOCK),
    DUNGEONS("Dungeons", ChatSourceGroup.SKYBLOCK),
    NPC("NPC & Bosses", ChatSourceGroup.SKYBLOCK),
    SKILLS("Skills & Levels", ChatSourceGroup.SKYBLOCK),
    SKYBLOCK_OTHER("Other SkyBlock", ChatSourceGroup.SKYBLOCK);

    companion object {
        val skyBlockSources: Set<ChatSource> = setOf(
            RARE_DROPS, LOOT_SHARE, FISHING, SACKS_STASH, ECONOMY, SLAYER, DUNGEONS, NPC, SKILLS, SKYBLOCK_OTHER,
        )
    }
}

@Serializable
internal enum class ChatTabIcon(val label: String) {
    NONE("None"),
    CHAT("Chat"),
    USERS("Party"),
    SHIELD("Guild"),
    HOUSE("Co-op"),
    MAIL("Private"),
    STAR("Star"),
    SPARKLE("Drops"),
    GIFT("Loot Share"),
    FISH("Fishing"),
    SWORD("Slayer"),
    SKULL("Dungeons"),
    COINS("Economy"),
    BELL("Alert"),
    TAG("Tag"),
}

@Serializable
internal enum class ChatSendTarget(val label: String) {
    AUTO("Auto"),
    NONE("None"),
    ALL_CHAT("All (/ac)"),
    PARTY("Party (/pc)"),
    GUILD("Guild (/gc)"),
    OFFICER("Officer (/oc)"),
    COOP("Co-op (/cc)"),
    PRIVATE_LAST("Last Whisper (/msg)"),
    COMMAND("Custom Command");

    companion object {
        fun parse(label: String): ChatSendTarget = entries.firstOrNull { it.label == label } ?: AUTO
    }
}

internal enum class ChatTabStyle(val label: String) {
    PILL("Pill"),
    UNDERLINE("Underline"),
    TOP_ACCENT("Top Accent"),
    OUTLINED("Outlined"),
    SOLID("Solid"),
    VANILLA("Vanilla");

    companion object {
        fun parse(label: String): ChatTabStyle = entries.firstOrNull { it.label == label } ?: UNDERLINE
    }
}

internal enum class ChatUnreadStyle(val label: String) {
    BADGE("Badge"),
    NUMBER("Number"),
    DOT("Dot"),
    HIDDEN("Hidden");

    companion object {
        fun parse(label: String): ChatUnreadStyle = entries.firstOrNull { it.label == label } ?: BADGE
    }
}

internal enum class ChatTabStylePreset(val label: String, val appearance: ChatTabAppearance) {
    MINIMAL(
        "Minimal",
        ChatTabAppearance(
            style = ChatTabStyle.UNDERLINE,
            stripBackground = true,
            showIcons = true,
            unreadStyle = ChatUnreadStyle.BADGE,
            textShadow = true,
            tabHeight = 14,
            tabPadding = 6,
            tabGap = 2,
            cornerRadius = 3,
            backgroundColor = 0x00101216,
            hoverColor = 0x70252934,
            selectedColor = 0xB8252934.toInt(),
            accentColor = 0xFF4A8CF7.toInt(),
            borderColor = 0x00FFFFFF,
            textColor = 0xFFB8BDC7.toInt(),
            selectedTextColor = 0xFFFFFFFF.toInt(),
            unreadColor = 0xFFFFD166.toInt(),
            stripColor = 0x980A0C10.toInt(),
        ),
    ),
    PILL(
        "Pill",
        ChatTabAppearance(
            style = ChatTabStyle.PILL,
            stripBackground = false,
            showIcons = true,
            unreadStyle = ChatUnreadStyle.BADGE,
            textShadow = true,
            tabHeight = 15,
            tabPadding = 7,
            tabGap = 3,
            cornerRadius = 8,
            backgroundColor = 0x96121419.toInt(),
            hoverColor = 0xC4222630.toInt(),
            selectedColor = 0xE6252B38.toInt(),
            accentColor = 0xFF4A8CF7.toInt(),
            borderColor = 0x38FFFFFF,
            textColor = 0xFFB8BDC7.toInt(),
            selectedTextColor = 0xFFFFFFFF.toInt(),
            unreadColor = 0xFFFFD166.toInt(),
        ),
    ),
    NEON(
        "Outlined",
        ChatTabAppearance(
            style = ChatTabStyle.OUTLINED,
            stripBackground = false,
            showIcons = true,
            unreadStyle = ChatUnreadStyle.DOT,
            textShadow = true,
            tabHeight = 14,
            tabPadding = 6,
            tabGap = 3,
            cornerRadius = 4,
            backgroundColor = 0x800D0F14.toInt(),
            hoverColor = 0xA81A1E28.toInt(),
            selectedColor = 0xB8222836.toInt(),
            accentColor = 0xFF60A5FA.toInt(),
            borderColor = 0x30FFFFFF,
            textColor = 0xFFAAB0BC.toInt(),
            selectedTextColor = 0xFFFFFFFF.toInt(),
            unreadColor = 0xFFF472B6.toInt(),
        ),
    ),
    SOLID(
        "Solid",
        ChatTabAppearance(
            style = ChatTabStyle.SOLID,
            stripBackground = false,
            showIcons = true,
            unreadStyle = ChatUnreadStyle.BADGE,
            textShadow = false,
            tabHeight = 14,
            tabPadding = 7,
            tabGap = 2,
            cornerRadius = 3,
            backgroundColor = 0x9912141A.toInt(),
            hoverColor = 0xC0242832.toInt(),
            selectedColor = 0xFF4A8CF7.toInt(),
            accentColor = 0xFF4A8CF7.toInt(),
            borderColor = 0x24FFFFFF,
            textColor = 0xFFC4C9D4.toInt(),
            selectedTextColor = 0xFFFFFFFF.toInt(),
            unreadColor = 0xFFFFD166.toInt(),
        ),
    ),
    VANILLA(
        "Vanilla",
        ChatTabAppearance(
            style = ChatTabStyle.VANILLA,
            stripBackground = false,
            showIcons = false,
            unreadStyle = ChatUnreadStyle.NUMBER,
            textShadow = true,
            tabHeight = 12,
            tabPadding = 5,
            tabGap = 2,
            cornerRadius = 0,
            backgroundColor = 0x80000000.toInt(),
            hoverColor = 0xA0303030.toInt(),
            selectedColor = 0xC0404040.toInt(),
            accentColor = 0xFFFFFFFF.toInt(),
            borderColor = 0x00FFFFFF,
            textColor = 0xFFAAAAAA.toInt(),
            selectedTextColor = 0xFFFFFFFF.toInt(),
            unreadColor = 0xFFFFFF55.toInt(),
        ),
    ),
}

internal enum class ChatTabTemplate(
    val label: String,
    val sources: Set<ChatSource>,
    val icon: ChatTabIcon,
    val accentColor: Int?,
    val sendTarget: ChatSendTarget,
) {
    SOCIAL("Social", setOf(ChatSource.GUILD, ChatSource.OFFICER, ChatSource.PARTY, ChatSource.PRIVATE), ChatTabIcon.STAR, 0xFFFFD166.toInt(), ChatSendTarget.AUTO),
    DROPS("Drops", setOf(ChatSource.RARE_DROPS, ChatSource.LOOT_SHARE, ChatSource.FISHING), ChatTabIcon.SPARKLE, 0xFFF59E0B.toInt(), ChatSendTarget.NONE),
    COMBAT("Dungeons & Slayer", setOf(ChatSource.DUNGEONS, ChatSource.SLAYER, ChatSource.PARTY), ChatTabIcon.SKULL, 0xFFF87171.toInt(), ChatSendTarget.PARTY),
    ECONOMY("Economy", setOf(ChatSource.ECONOMY, ChatSource.SACKS_STASH), ChatTabIcon.COINS, 0xFF34D399.toInt(), ChatSendTarget.NONE),
}

internal data class ChatTabAppearance(
    val style: ChatTabStyle = ChatTabStyle.UNDERLINE,
    val stripBackground: Boolean = false,
    val showIcons: Boolean = true,
    val unreadStyle: ChatUnreadStyle = ChatUnreadStyle.BADGE,
    val textShadow: Boolean = true,
    val tabHeight: Int = 14,
    val tabPadding: Int = 6,
    val tabGap: Int = 2,
    val cornerRadius: Int = 3,
    val xOffset: Int = 2,
    val yOffset: Int = 15,
    val backgroundColor: Int = 0x8C101216.toInt(),
    val hoverColor: Int = 0xB820242D.toInt(),
    val selectedColor: Int = 0xDC262B36.toInt(),
    val accentColor: Int = 0xFF4A8CF7.toInt(),
    val borderColor: Int = 0x38FFFFFF,
    val textColor: Int = 0xFFB8BDC7.toInt(),
    val selectedTextColor: Int = 0xFFFFFFFF.toInt(),
    val unreadColor: Int = 0xFFFFD166.toInt(),
    val stripColor: Int = 0x780A0C0F,
    val showEditButton: Boolean = true,
)

@Serializable
internal data class ChatTabDefinition(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val matchAll: Boolean = false,
    val sources: Set<ChatSource> = emptySet(),
    val players: List<String> = emptyList(),
    val onlyListedPlayers: Boolean = false,
    val includeFilters: List<String> = emptyList(),
    val excludeFilters: List<String> = emptyList(),
    val sendTarget: ChatSendTarget = ChatSendTarget.AUTO,
    val sendCommand: String = "",
    val icon: ChatTabIcon = ChatTabIcon.NONE,
    val accentColor: Int? = null,
    val textColor: Int? = null,
)

@Serializable
internal data class ChatTabsFile(val tabs: List<ChatTabDefinition> = emptyList())

internal data class ClassifiedChatMessage(
    val sources: Set<ChatSource>,
    val player: String?,
    val clean: String,
)

internal sealed interface ChatTextMatcher {
    fun matches(clean: String): Boolean

    data class Literal(val needle: String) : ChatTextMatcher {
        override fun matches(clean: String): Boolean = clean.contains(needle, ignoreCase = true)
    }

    class Pattern(private val regex: Regex) : ChatTextMatcher {
        override fun matches(clean: String): Boolean =
            DeadlineRegex.containsMatchIn(regex, clean, REGEX_TIMEOUT_NANOS) == TimedMatch.MATCHED
    }

    companion object {
        private const val REGEX_TIMEOUT_NANOS = 1_500_000L
        private const val REGEX_PREFIX = "re:"

        fun parse(raw: String): ChatTextMatcher? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.startsWith(REGEX_PREFIX, ignoreCase = true)) {
                val pattern = trimmed.substring(REGEX_PREFIX.length).trim()
                if (pattern.isEmpty()) return null
                return try {
                    Pattern(Regex(pattern, RegexOption.IGNORE_CASE))
                } catch (_: PatternSyntaxException) {
                    null
                }
            }
            return Literal(trimmed)
        }

        fun validate(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            if (!trimmed.startsWith(REGEX_PREFIX, ignoreCase = true)) return null
            val pattern = trimmed.substring(REGEX_PREFIX.length).trim()
            if (pattern.isEmpty()) return "regex pattern after re: is empty"
            return try {
                Regex(pattern, RegexOption.IGNORE_CASE)
                null
            } catch (error: PatternSyntaxException) {
                "invalid regex: ${error.description ?: "syntax error"}"
            }
        }
    }
}

internal class CompiledChatTab(val definition: ChatTabDefinition) {
    val id: String get() = definition.id
    val players: Set<String> = definition.players.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
    val includes: List<ChatTextMatcher> = definition.includeFilters.mapNotNull(ChatTextMatcher::parse)
    val excludes: List<ChatTextMatcher> = definition.excludeFilters.mapNotNull(ChatTextMatcher::parse)

    fun matches(message: ClassifiedChatMessage): Boolean {
        if (excludes.any { it.matches(message.clean) }) return false
        if (definition.matchAll) return true
        val playerHit = message.player != null && message.player.lowercase(Locale.ROOT) in players
        val sourceHit = definition.sources.any { it in message.sources }
        val includeHit = includes.any { it.matches(message.clean) }
        if (definition.onlyListedPlayers && players.isNotEmpty()) {
            return if (definition.sources.isEmpty() && includes.isEmpty()) playerHit
            else playerHit && (sourceHit || includeHit)
        }
        return sourceHit || playerHit || includeHit
    }
}

internal object ChatTabsCodec {
    const val ALL_TAB_ID = "all"
    private const val MAX_NAME_LENGTH = 24
    private const val MAX_TABS = 32
    private val idSafe = Regex("[^a-z0-9_-]+")
    private val playerName = Regex("^[A-Za-z0-9_]{1,16}$")

    fun defaultTabs(): List<ChatTabDefinition> = listOf(
        ChatTabDefinition(
            id = ALL_TAB_ID,
            name = "all",
            enabled = true,
            matchAll = true,
            sendTarget = ChatSendTarget.NONE,
            icon = ChatTabIcon.CHAT,
        ),
        ChatTabDefinition(
            id = "party",
            name = "party",
            enabled = true,
            sources = setOf(ChatSource.PARTY),
            sendTarget = ChatSendTarget.PARTY,
            icon = ChatTabIcon.USERS,
        ),
        ChatTabDefinition(
            id = "guild",
            name = "guild",
            enabled = true,
            sources = setOf(ChatSource.GUILD, ChatSource.OFFICER),
            sendTarget = ChatSendTarget.GUILD,
            icon = ChatTabIcon.SHIELD,
        ),
        ChatTabDefinition(
            id = "coop",
            name = "co-op",
            enabled = true,
            sources = setOf(ChatSource.COOP),
            sendTarget = ChatSendTarget.COOP,
            icon = ChatTabIcon.HOUSE,
        ),
        ChatTabDefinition(
            id = "private",
            name = "private",
            enabled = true,
            sources = setOf(ChatSource.PRIVATE),
            sendTarget = ChatSendTarget.PRIVATE_LAST,
            icon = ChatTabIcon.MAIL,
        ),
        ChatTabDefinition(
            id = "drops",
            name = "drops",
            enabled = true,
            sources = setOf(ChatSource.RARE_DROPS, ChatSource.LOOT_SHARE),
            sendTarget = ChatSendTarget.NONE,
            icon = ChatTabIcon.SPARKLE,
        ),
        ChatTabDefinition(
            id = "skyblock",
            name = "skyblock",
            enabled = true,
            sources = ChatSource.skyBlockSources,
            sendTarget = ChatSendTarget.NONE,
            icon = ChatTabIcon.STAR,
        ),
    )

    fun decode(content: String): List<ChatTabDefinition> {
        val decoded = JsonFiles.prettyJson.decodeFromString<ChatTabsFile>(content).tabs
        require(decoded.size <= MAX_TABS) { "too many chat tabs" }
        val cleaned = normalize(decoded)
        require(cleaned.isNotEmpty() || decoded.isEmpty()) { "invalid chat tabs" }
        return cleaned
    }

    fun encode(tabs: List<ChatTabDefinition>): String? {
        val cleaned = normalize(tabs)
        if (cleaned.isEmpty() || cleaned == defaultTabs()) return null
        return JsonFiles.prettyJson.encodeToString(ChatTabsFile(cleaned))
    }

    fun normalize(tabs: List<ChatTabDefinition>): List<ChatTabDefinition> {
        if (tabs.isEmpty()) return emptyList()
        val usedIds = HashSet<String>()
        val result = ArrayList<ChatTabDefinition>(minOf(tabs.size, MAX_TABS))
        for (raw in tabs) {
            if (result.size >= MAX_TABS) break
            val name = cleanName(raw.name)
            if (name.isEmpty()) continue
            val id = uniqueId(raw.id.ifBlank { name }, usedIds)
            val players = normalizePlayers(raw.players)
            val includes = normalizeFilters(raw.includeFilters)
            val excludes = normalizeFilters(raw.excludeFilters)
            val command = ShortcutRegistry.sanitizeCommand(raw.sendCommand).orEmpty()
            result += raw.copy(
                id = id,
                name = name,
                sources = ChatSource.entries.filterTo(LinkedHashSet()) { it in raw.sources },
                players = players,
                onlyListedPlayers = raw.onlyListedPlayers && players.isNotEmpty(),
                includeFilters = includes,
                excludeFilters = excludes,
                sendCommand = command,
            )
        }
        return result
    }

    fun cleanName(raw: String): String = raw.trim().replace(Regex("\\s+"), " ").take(MAX_NAME_LENGTH)

    fun normalizePlayers(raw: Collection<String>): List<String> {
        val seen = HashSet<String>()
        val result = ArrayList<String>()
        for (entry in raw) {
            val name = entry.trim()
            if (!playerName.matches(name)) continue
            if (seen.add(name.lowercase(Locale.ROOT))) result += name
        }
        return result
    }

    fun parsePlayerInput(input: String): List<String> =
        normalizePlayers(input.split(',', ' ', ';', '\n', '\r'))

    fun isValidPlayerName(name: String): Boolean = playerName.matches(name.trim())

    fun normalizeFilters(raw: Collection<String>): List<String> {
        val seen = LinkedHashSet<String>()
        for (entry in raw) {
            val trimmed = entry.trim()
            if (trimmed.isNotEmpty()) seen += trimmed
        }
        return seen.toList()
    }

    fun parseFilterList(text: String): List<String> =
        normalizeFilters(text.split(',', '\n', '\r'))

    fun filterProblem(text: String): String? =
        text.split(',', '\n', '\r').firstNotNullOfOrNull(ChatTextMatcher::validate)

    fun nextId(name: String, existing: Collection<String>): String = uniqueId(name, existing.toHashSet())

    private fun uniqueId(seed: String, used: MutableSet<String>): String {
        val base = seed.lowercase(Locale.ROOT).replace(idSafe, "_").trim('_').ifEmpty { "tab" }
        if (used.add(base)) return base
        var n = 2
        while (true) {
            val candidate = "${base}_$n"
            if (used.add(candidate)) return candidate
            n++
        }
    }

    fun summary(tab: ChatTabDefinition): String {
        if (tab.matchAll) {
            return if (tab.excludeFilters.isEmpty()) "all messages" else "all, -${tab.excludeFilters.size} excluded"
        }
        val parts = ArrayList<String>()
        when {
            tab.sources == ChatSource.skyBlockSources -> parts += "skyblock"
            tab.sources.size <= 2 -> tab.sources.forEach { parts += it.label.lowercase(Locale.ROOT) }
            else -> parts += "${tab.sources.size} sources"
        }
        if (tab.players.isNotEmpty()) {
            parts += if (tab.players.size == 1) tab.players.single() else "${tab.players.size} players"
        }
        if (tab.includeFilters.isNotEmpty()) {
            parts += if (tab.includeFilters.size == 1) "\"${tab.includeFilters.single()}\"" else "${tab.includeFilters.size} filters"
        }
        return if (parts.isEmpty()) "no sources" else parts.joinToString(", ")
    }
}

internal class ChatTabsStore(private val path: Path) {
    fun load(): List<ChatTabDefinition> =
        JsonFiles.readRecoverable(path) { content, _ -> ChatTabsCodec.decode(content) }
            ?.takeIf { it.isNotEmpty() }
            ?: ChatTabsCodec.defaultTabs()

    fun save(tabs: List<ChatTabDefinition>) =
        JsonFiles.writeOrDelete(path, "gsm-chat-tabs-", ChatTabsCodec.encode(tabs))
}

internal object ChatTabsMigration {
    private val legacyLabelToId = mapOf(
        "party" to "party",
        "guild" to "guild",
        "co-op" to "coop",
        "private" to "private",
        "skyblock" to "skyblock",
    )

    fun run(config: ConfigManager, store: () -> ChatTabsStore): Boolean =
        config.migrateRetiredSettings(listOf(migration(store)))

    fun migration(store: () -> ChatTabsStore) =
        ConfigManager.RetiredMigration(ChatTabs) { retired -> migrate(retired, store) }

    private fun migrate(retired: Map<String, JsonElement>, resolveStore: () -> ChatTabsStore): Set<String> {
        val raw = retired["tabs"] ?: return emptySet()
        val array = raw as? JsonArray ?: return setOf("tabs")
        val selected = array.mapNotNullTo(HashSet()) { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content }
        val enabledIds = selected.mapNotNullTo(HashSet()) { legacyLabelToId[it] }
        val defaults = ChatTabsCodec.defaultTabs()
        val migrated = defaults.map { tab ->
            when {
                tab.id == ChatTabsCodec.ALL_TAB_ID -> tab
                tab.id in legacyLabelToId.values -> tab.copy(enabled = tab.id in enabledIds)
                else -> tab
            }
        }
        val target = resolveStore()
        if (target.load() == defaults && migrated != defaults) {
            target.save(migrated)
        }
        return setOf("tabs")
    }
}

internal class ChatTabState {
    var activeId: String = ChatTabsCodec.ALL_TAB_ID
        private set
    var privatePartner: String? = null
        private set
    private val unread = HashMap<String, Int>()

    fun select(id: String): Boolean {
        unread.remove(id)
        if (id == activeId) return false
        activeId = id
        return true
    }

    fun ensureValid(visibleTabs: List<CompiledChatTab>): Boolean {
        if (visibleTabs.isEmpty()) return false
        if (visibleTabs.any { it.id == activeId }) return false
        activeId = visibleTabs.first().id
        unread.remove(activeId)
        return true
    }

    fun received(
        message: ClassifiedChatMessage,
        visibleTabs: List<CompiledChatTab>,
        allIgnoresOtherTabs: Boolean = true,
    ) {
        val active = visibleTabs.firstOrNull { it.id == activeId }
        if (active != null && !active.definition.matchAll && active.matches(message)) return
        val matchedSpecific = visibleTabs.filter { !it.definition.matchAll && it.matches(message) }
        val hasOtherTab = matchedSpecific.isNotEmpty()
        for (tab in visibleTabs) {
            if (tab.id == activeId) continue
            if (tab.definition.matchAll) {
                if (tab.matches(message) && (!allIgnoresOtherTabs || !hasOtherTab)) {
                    unread.merge(tab.id, 1, Int::plus)
                }
            } else if (tab in matchedSpecific) {
                unread.merge(tab.id, 1, Int::plus)
            }
        }
    }

    fun unread(id: String): Int = unread[id] ?: 0

    fun receiveWhisper(line: String, hasDraft: Boolean) {
        ChatTabsLogic.privatePartner(line, ignoreIncoming = hasDraft)?.let { privatePartner = it }
    }

    fun reset(defaultId: String = ChatTabsCodec.ALL_TAB_ID) {
        activeId = defaultId
        privatePartner = null
        unread.clear()
    }
}

internal object ChatTabsLogic {
    private val partyChat = Regex("""^Party(?: Finder)? > """)
    private val partyFinderChat = Regex("""^Party Finder > """)
    private val rankOrLevel = """(?:\[\d+] )?(?:[^\w\s\[]{1,2} )?(?:\[[^]]+] )?"""
    private val partyInvite = Regex("""^(?:-+\R)?$rankOrLevel(\w{1,16}) has invited you to join their party!""")
    private val partyNotice = Regex(
        """^(?:You have joined .+ party!|You left the party\.|The party was disbanded.*|You are not (?:currently )?in a party.*|""" +
            """You have been kicked from the party.*|Party (?:Leader|Moderators|Members)\b.*|.+ (?:joined|left) the party\.|""" +
            """.+ (?:has )?invited .+ to (?:the|your|their) party!.*|.+ has disbanded the party!|.+ has been removed from the party\.|""" +
            """.+ (?:has been|was) (?:promoted|demoted) .*|The party was transferred to .*|You are now the party leader[.!]?|""" +
            """The party leader,? $rankOrLevel\w{1,16} has (?:disconnected, .*|rejoined\.)|""" +
            """The party invite (?:from|to) $rankOrLevel\w{1,16} has expired\.|(?:SkyBlock )?Party Warp.*)$""",
    )
    private val guildChat = Regex("""^Guild > """)
    private val guildExp = Regex("""^You earned [\d,]+ GEXP\b""")
    private val officerChat = Regex("""^Officer > """)
    private val privateMessage = Regex("""^(?!From stash: )(?:From|To) (?:\[[^]]+] )?\w{1,16}: """)
    private val coopChat = Regex("""^Co-op > """)
    private val friendActivity = Regex(
        """^(?:Friend > (?:\[[^]]+] )?\w{1,16} (?:joined|left)\.|Friend request from |You are now friends with |You removed .+ from your friends list)""",
    )
    private val systemBracketPrefix = Regex(
        """^(?:\[(?:NPC|BOSS|Mayor|Bazaar|Auction|Sacks|STATUE|WATCHDOG|GSM)\b|(?:Mort|Watcher|Deaths|Kills|Tip|Note|Warning|Error|Hint|Reward|Loot|Drops|Stats|Summary|Status):\s)""",
    )

    private val channelSender = Regex(
        """^(?:Party|Guild|Officer|Co-op|All) > (?:\[\d+] )?(?:[^\w\s\[]{1,2} )?(?:\[[^]]+] )?(\w{1,16})(?: [^\s:]{1,16}){0,2}: """,
    )
    private val privateCounterpart = Regex("""^(?:From|To) (?:\[[^]]+] )?(\w{1,16}): """)
    private val publicSender = Regex(
        """^(?:\[\d+] )?(?:[^\w\s\[]{1,2} )?(?:\[[^]]+] )?(\w{1,16})(?:\s+[^\w\s:]{1,3})?: """,
    )
    private val noticeSenders = listOf(
        Regex("""^(?:Friend|Guild) > (?:\[[^]]+] )?(\w{1,16}) (?:joined|left)\."""),
        Regex("""^Party Finder > (\w{1,16}) joined """),
        Regex("""^$rankOrLevel(\w{1,16}) (?:joined|left) the party\."""),
        partyInvite,
        Regex("""^You have joined $rankOrLevel(\w{1,16})['’]s? party!"""),
        Regex("""^Friend request from $rankOrLevel(\w{1,16})"""),
        Regex("""^You are now friends with $rankOrLevel(\w{1,16})"""),
        Regex("""^You removed $rankOrLevel(\w{1,16}) from your friends list"""),
        Regex("""^$rankOrLevel(\w{1,16}) (?:has disbanded the party|has been removed from the party|(?:has been|was) (?:promoted|demoted))"""),
    )

    private val lootShare = Regex("""^(?:LOOT SHARE!?\b|SUPER WOW! .+ lootshared\b)|\bloot ?shared?\b""", RegexOption.IGNORE_CASE)
    private val dropLine = Regex(
        """^(?:[⛃\p{Co}]\s*)?(?:(?:UNCOMMON|RARE|VERY RARE|CRAZY RARE|INSANE|PRAY TO RNGESUS|PET|ENCHANTED BOOK|EXTRAORDINARY|SPECIAL|MYTHIC|LEGENDARY|MOB) DROP!|""" +
            """(?:RARE|VERY RARE|CRAZY RARE) CROP!|RARE REWARD!|RNG METER!|RNGESUS INCARNATE!|NEW DROP!|""" +
            """(?:SUPER )?WOW! .+ (?:found|lootshared) .+ Dye|""" +
            """You dropped [\d,]+x |You dug out |Wow! You dug out |You received .+ (?:for killing|Shards?)|You obtained |""" +
            """CHARM! |SYPHON! |FUSION! |You caught .+ Shards?\b)""",
    )
    private val fishingLine = Regex(
        """^(?:(?:GOOD|GREAT|OUTSTANDING) CATCH!|DOUBLE HOOK!|(?:[♔\p{Co}]\s*)?TROPHY (?:FISH|FROG)!|""" +
            """TREASURE!|NEW DISCOVERY!|It's a Double Hook!|A Vanquisher is spawning nearby!)""",
    )
    private val sacksStashLine = Regex(
        """^(?:\[Sacks] |From stash: |You picked up .+ from your (?:item|material) stash|Moved [\d,]+ .+ from your Sacks |""" +
            """You have [\d,]+ (?:items?|materials?) stashed away!|\(This totals [\d,]+ types? of (?:items?|materials?) stashed!\))""",
    )
    private val economyLine = Regex(
        """^(?:\[Bazaar] |\[Auction] |You purchased .+ for [\d,.]+ coins|You claimed [\d,.]+ coins|Trade completed with |""" +
            """You (?:accepted|cancelled|declined) the trade|You received [\d,.]+ coins from |(?:BIN )?Auction started for |""" +
            """You collected [\d,.]+ coins from selling .+ in an auction!|""" +
            """You claimed .+ from (?:$rankOrLevel\w{1,16}['’]s|(?:your|the) expired) auction!|""" +
            """Claiming BIN auction\.\.\.|Setting up the auction\.\.\.|$rankOrLevel\w{1,16} (?:created a BIN auction for |collected an auction for )|""" +
            """You were outbid by |(?:Deposited|Withdrew) [\d,.]+ coins)""",
    )
    private val slayerLine = Regex(
        """^(?:SLAYER QUEST (?:STARTED|COMPLETE|FAILED|CANCELLED)!|NICE! SLAYER BOSS SLAIN!|Your Slayer Quest has been cancelled!|""" +
            """SLAYER (?:MINI-?)?BOSS\b|Your Slayer Kill gave you |You received kill credit for assisting on a slayer miniboss!|""" +
            """Visit Maddox in the Hub's tavern to complete Slayer quests!|(?:» )?\w+ Slayer LVL \d+|""" +
            """(?:» )?Talk to Maddox to claim your .+ Slayer XP!|LVL UP! .+ Slayer LVL |RNG Meter - )""",
    )
    private val dungeonLine = Regex(
        """^(?:\[BOSS] |\[STATUE] |☠ .+ (?:became a ghost|died|was killed)\.|DUNGEON BUFF!|PUZZLE SOLVED!|PUZZLE FAIL!|""" +
            """KEY PICKED UP!|A Blessing of |(?:Master Mode )?(?:The )?Catacombs - |☠ Defeated .+ in [\dhms ]+|""" +
            """Team Score: \d+ \([A-Z+]{1,2}\)|EXTRA STATS|MILESTONE [IVX]+:|Mort:|The Watcher:|""" +
            """Your .+ Milestone has been reached|(?:Wither|Blood) Key was picked up)""",
    )
    private val npcLine = Regex("""^\[(?:NPC|BOSS|Mayor)] """)
    private val skillsLine = Regex(
        """^(?:(?:SKILL|SKYBLOCK|COLLECTION|CATACOMBS|CLASS|BESTIARY|PET) LEVEL UP\b|Your .+ leveled up to level \d+!|""" +
            """(?:You gained )?\+[\d,]+ SkyBlock XP\b|BESTIARY (?:FAMILY UNLOCKED|MILESTONE)|HEART OF THE MOUNTAIN|COMMISSION COMPLETE|.+ Commission Complete!)""",
    )
    private val chatChannelCommand = Regex("""^chat\s+(\S+)\s*$""", RegexOption.IGNORE_CASE)

    fun classify(raw: String): ClassifiedChatMessage {
        val clean = stripFormatting(raw).trim()
        if (clean.isEmpty()) return ClassifiedChatMessage(setOf(ChatSource.SKYBLOCK_OTHER), null, clean)

        val sources = LinkedHashSet<ChatSource>(2)
        var isPlayerChat = false

        when {
            guildChat.containsMatchIn(clean) -> {
                sources += ChatSource.GUILD
                isPlayerChat = ':' in clean
            }
            officerChat.containsMatchIn(clean) -> {
                sources += ChatSource.OFFICER
                isPlayerChat = true
            }
            partyChat.containsMatchIn(clean) -> {
                sources += ChatSource.PARTY
                if (partyFinderChat.containsMatchIn(clean)) sources += ChatSource.DUNGEONS
                else isPlayerChat = true
            }
            privateMessage.containsMatchIn(clean) -> {
                sources += ChatSource.PRIVATE
                isPlayerChat = true
            }
            coopChat.containsMatchIn(clean) -> {
                sources += ChatSource.COOP
                isPlayerChat = true
            }
            friendActivity.containsMatchIn(clean) -> {
                sources += ChatSource.FRIEND_ACTIVITY
            }
            !systemBracketPrefix.containsMatchIn(clean) && publicChatBody(clean) != null -> {
                sources += ChatSource.PUBLIC
                isPlayerChat = true
            }
            partyInvite.containsMatchIn(clean) || partyNotice.matches(clean) -> {
                sources += ChatSource.PARTY
            }
            guildExp.containsMatchIn(clean) -> {
                sources += ChatSource.GUILD
            }
        }

        if (!isPlayerChat && sources.isEmpty()) {
            if (lootShare.containsMatchIn(clean)) sources += ChatSource.LOOT_SHARE
            if (dropLine.containsMatchIn(clean) || RareDropParser.parse(raw) != null) sources += ChatSource.RARE_DROPS
            if (fishingLine.containsMatchIn(clean) || FishingParsers.doubleHook(clean) ||
                FishingParsers.caughtCreature(clean) != null || FishingParsers.isTreasureCatch(clean)
            ) {
                sources += ChatSource.FISHING
            }
            if (sacksStashLine.containsMatchIn(clean)) sources += ChatSource.SACKS_STASH
            if (economyLine.containsMatchIn(clean)) sources += ChatSource.ECONOMY
            if (slayerLine.containsMatchIn(clean) ||
                (clean.startsWith("MINIBOSS!") || clean.startsWith("Your hit ") || clean.startsWith("Strike ")) &&
                SlayerHelpersLogic.chatSpam(clean) != null
            ) {
                sources += ChatSource.SLAYER
            }
            if (dungeonLine.containsMatchIn(clean)) sources += ChatSource.DUNGEONS
            if (npcLine.containsMatchIn(clean)) sources += ChatSource.NPC
            if (skillsLine.containsMatchIn(clean)) sources += ChatSource.SKILLS
            if (sources.isEmpty()) sources += ChatSource.SKYBLOCK_OTHER
        }

        val player = extractPlayer(clean, sources)
        return ClassifiedChatMessage(sources, player, clean)
    }

    fun extractPlayer(clean: String, sources: Set<ChatSource>): String? {
        if (ChatSource.PRIVATE in sources) return privateCounterpart.find(clean)?.groupValues?.get(1)
        if (ChatSource.PARTY in sources || ChatSource.GUILD in sources || ChatSource.OFFICER in sources || ChatSource.COOP in sources) {
            channelSender.find(clean)?.groupValues?.get(1)?.let { return it }
        }
        if (ChatSource.PUBLIC in sources) {
            publicSender.find(clean)?.groupValues?.get(1)?.let { return it }
        }
        for (pattern in noticeSenders) {
            pattern.find(clean)?.groupValues?.get(1)?.let { return it }
        }
        return null
    }

    fun privatePartner(raw: String, ignoreIncoming: Boolean = false): String? {
        val line = stripFormatting(raw).trim()
        if (line.startsWith("From stash: ") || ignoreIncoming && line.startsWith("From ")) return null
        return privateCounterpart.find(line)?.groupValues?.get(1)
    }

    fun routePreview(tab: ChatTabDefinition, partner: String?): String? {
        val sample = routedCommand(tab, "x", partner) ?: return when {
            requiresPrivatePartner(tab) -> "/msg ?"
            else -> null
        }
        return "/" + sample.removeSuffix(" x")
    }

    fun routedCommand(tab: ChatTabDefinition, message: String, partner: String?): String? {
        if (message.isBlank() || message.startsWith("/")) return null
        return when (tab.sendTarget) {
            ChatSendTarget.NONE -> null
            ChatSendTarget.ALL_CHAT -> "ac $message"
            ChatSendTarget.PARTY -> "pc $message"
            ChatSendTarget.GUILD -> "gc $message"
            ChatSendTarget.OFFICER -> "oc $message"
            ChatSendTarget.COOP -> "cc $message"
            ChatSendTarget.PRIVATE_LAST -> partner?.let { "msg $it $message" }
            ChatSendTarget.COMMAND -> ShortcutRegistry.sanitizeCommand(tab.sendCommand)?.let { "$it $message" }
            ChatSendTarget.AUTO -> autoRoutedCommand(tab, message, partner)
        }
    }

    fun requiresPrivatePartner(tab: ChatTabDefinition): Boolean =
        tab.sendTarget == ChatSendTarget.PRIVATE_LAST ||
            (tab.sendTarget == ChatSendTarget.AUTO && !tab.matchAll && tab.sources == setOf(ChatSource.PRIVATE) &&
                tab.players.isEmpty() && tab.includeFilters.isEmpty())

    private fun autoRoutedCommand(tab: ChatTabDefinition, message: String, partner: String?): String? {
        if (tab.matchAll) return null
        if (tab.players.size == 1 && tab.sources.isEmpty() && tab.includeFilters.isEmpty()) {
            return "msg ${tab.players.single()} $message"
        }
        if (tab.players.isNotEmpty() || tab.includeFilters.isNotEmpty()) return null
        return when (tab.sources) {
            setOf(ChatSource.PARTY) -> "pc $message"
            setOf(ChatSource.GUILD), setOf(ChatSource.GUILD, ChatSource.OFFICER) -> "gc $message"
            setOf(ChatSource.OFFICER) -> "oc $message"
            setOf(ChatSource.COOP) -> "cc $message"
            setOf(ChatSource.PRIVATE) -> partner?.let { "msg $it $message" }
            else -> null
        }
    }

    fun tabIdForChatCommand(command: String, tabs: List<ChatTabDefinition>): String? {
        val channel = chatChannelCommand.find(command.trim())?.groupValues?.get(1)?.lowercase(Locale.ROOT) ?: return null
        return when (channel) {
            "a", "all" -> tabs.firstOrNull { it.matchAll }?.id
            "p", "party" -> tabs.firstOrNull { it.sendTarget == ChatSendTarget.PARTY || it.sources == setOf(ChatSource.PARTY) }?.id
                ?: tabs.firstOrNull { ChatSource.PARTY in it.sources }?.id
            "g", "guild" -> tabs.firstOrNull {
                it.sendTarget == ChatSendTarget.GUILD || it.sources == setOf(ChatSource.GUILD, ChatSource.OFFICER) || it.sources == setOf(ChatSource.GUILD)
            }?.id ?: tabs.firstOrNull { ChatSource.GUILD in it.sources }?.id
            "o", "officer" -> tabs.firstOrNull { it.sendTarget == ChatSendTarget.OFFICER || it.sources == setOf(ChatSource.OFFICER) }?.id
                ?: tabs.firstOrNull { ChatSource.OFFICER in it.sources }?.id
                ?: tabs.firstOrNull { ChatSource.GUILD in it.sources }?.id
            "co", "coop", "skyblock-coop" -> tabs.firstOrNull { it.sendTarget == ChatSendTarget.COOP || it.sources == setOf(ChatSource.COOP) }?.id
                ?: tabs.firstOrNull { ChatSource.COOP in it.sources }?.id
            else -> null
        }
    }

    fun layout(widths: List<Int>, startX: Int, gap: Int): List<IntRange> {
        var x = startX
        return widths.map { width ->
            val range = x until x + width
            x += width + gap
            range
        }
    }

    fun clampScroll(ranges: List<IntRange>, viewportStart: Int, viewportWidth: Int, currentOffset: Int, focusIndex: Int? = null): Int {
        if (ranges.isEmpty() || viewportWidth <= 0) return 0
        val contentWidth = (ranges.last().last + 1 - viewportStart).coerceAtLeast(0)
        val maxScroll = (contentWidth - viewportWidth).coerceAtLeast(0)
        var offset = currentOffset.coerceIn(0, maxScroll)
        if (focusIndex != null && focusIndex in ranges.indices) {
            val tab = ranges[focusIndex]
            val localLeft = tab.first - viewportStart
            val localRight = tab.last + 1 - viewportStart
            if (localLeft < offset) offset = localLeft
            else if (localRight > offset + viewportWidth) offset = localRight - viewportWidth
            offset = offset.coerceIn(0, maxScroll)
        }
        return offset
    }
}
