package dev.gsm.features.general

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.features.chat.StyledLine
import dev.gsm.mixin.ChatComponentAccess
import net.minecraft.client.Minecraft
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.HoverEvent
import net.minecraft.network.chat.MutableComponent
import net.minecraft.network.chat.Style

@GsmFeature
internal object StreamerMode : Feature("streamer_mode", "Streamer Mode", "hides your name, lobby id and other private info", Category.GENERAL) {
    private val hideName = toggle("hide_name", "Hide Your Name", true)
    private val alias = text("alias", "Shown Instead of Your Name", "you", hideName::value).describedAs("color codes work, like &6me")
    private val hideLobby = toggle("hide_lobby", "Hide Lobby ID", true)
    private val hideProfile = toggle("hide_profile_id", "Hide Profile ID", true)
    private val hidePlayers = toggle("hide_players", "Hide Friend and Guild Names")
        .describedAs("in friend and guild chat, lists and join messages")
    private val players = PlayerAliases()
    private var shownRevision = configRevision.value

    init {
        GsmMod.events.subscribe<ClientTickEvent> { event ->
            val revision = configRevision.value
            if (revision != shownRevision) {
                shownRevision = revision
                (event.client.gui.hud.chat as ChatComponentAccess).`gsm$refreshTrimmedMessages`()
            }
        }
    }

    @JvmStatic
    fun replace(text: String): String {
        if (!enabled || text.isEmpty()) return text
        return StreamerText.replace(text, ownName(), alias.value, hideLobby.value)
    }

    @JvmStatic
    fun line(line: MutableComponent): MutableComponent {
        if (!enabled) return line
        val styled = StyledLine.of(line)
        return if (styled.hide(StreamerText.edits(styled.text, ownName(), alias.value, hideLobby.value))) styled.toComponent() else line
    }

    @JvmStatic
    fun chatLine(message: Component): Component {
        if (!enabled) return message
        val styled = StyledLine.of(message)
        val text = styled.text
        val name = ownName()
        val others = if (hidePlayers.value) StreamerText.socialNames(text) - name else emptySet()
        val edits = StreamerText.edits(text, name, alias.value, hideLobby.value) +
            (if (hideProfile.value) StreamerText.profileIds(text) else emptyList()) +
            StreamerText.nameEdits(text, others.associateWith(players::of)) +
            (if (hidePlayers.value) StreamerText.guildNames(text) else emptyList())
        if (others.isNotEmpty()) {
            styled.restyle(text.indices) { style ->
                if (others.any { style.eventText().contains(it, ignoreCase = true) }) style.withClickEvent(null).withHoverEvent(null) else style
            }
        }
        return if (styled.hide(edits)) styled.toComponent() else message
    }

    private fun ownName(): String = if (hideName.value) Minecraft.getInstance().user.name else ""

    private fun StyledLine.hide(edits: List<StreamerText.Edit>): Boolean {
        var untouched = Int.MAX_VALUE
        for (edit in edits.sortedByDescending { it.range.first }) {
            if (edit.range.last >= untouched) continue
            replace(edit.range, edit.text)
            untouched = edit.range.first
        }
        return edits.isNotEmpty()
    }

    private fun Style.eventText(): String {
        if (clickEvent == null && hoverEvent == null) return ""
        val hover = (hoverEvent as? HoverEvent.ShowText)?.value()?.string ?: hoverEvent
        return "$clickEvent$hover"
    }
}

internal class PlayerAliases {
    private val aliases = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > MAX_ALIASES
    }

    fun of(name: String): String = aliases.getOrPut(name.lowercase()) {
        generateSequence { "Player${ALIAS_NUMBERS.random()}" }.first { it !in aliases.values }
    }

    private companion object {
        const val MAX_ALIASES = 512
        val ALIAS_NUMBERS = 1000..9999
    }
}

internal object StreamerText {
    data class Edit(val range: IntRange, val text: String)

    private val lobby = Regex("""(?<![A-Za-z0-9])(?:mini|mega|m|M)\d{1,4}[A-Z]{1,3}(?![A-Za-z0-9])""")
    private val profileId = Regex("""(?<=Profile ID: )[0-9a-fA-F-]{32,36}""")
    private val aliasColor = Regex("""&(?=[0-9a-fk-orA-FK-OR])""")
    private val guildName = Regex("""(?<=Guild Name: )\S[^\n]*""")
    private val friendLine = Regex("""^(?:\[[^]]+] )*(\w{1,16}) is """, RegexOption.MULTILINE)
    private val guildMember = Regex("""(\w{1,16}) ●""")
    private val socialLine = Regex(
        """^(?:\[[^]]+] )*(?:Friend|Guild|Officer|G|O) > (?:\[[^]]+] )*(\w{1,16})(?: \[[^]]+])*(?: joined\.| left\.|:)""",
        RegexOption.MULTILINE,
    )
    private const val HIDDEN = "hidden"
    private const val HIDDEN_GUILD = "Hidden Guild"
    private const val MIN_NAME_LENGTH = 3
    private const val CODE_PREFIX = '§'

    fun replace(text: String, name: String, alias: String, hideLobby: Boolean): String {
        val edits = edits(text, name, alias, hideLobby)
        if (edits.isEmpty()) return text
        return buildString {
            var start = 0
            for (edit in edits.sortedBy { it.range.first }) {
                if (edit.range.first < start) continue
                append(text, start, edit.range.first).append(edit.text)
                if (CODE_PREFIX in edit.text) append(CODE_PREFIX).append('r').append(activeCodes(text, edit.range.first))
                start = edit.range.last + 1
            }
            append(text, start, text.length)
        }
    }

    fun edits(text: String, name: String, alias: String, hideLobby: Boolean): List<Edit> {
        val hidesName = name.length >= MIN_NAME_LENGTH && text.contains(name, ignoreCase = true) && !alias.contains(name, ignoreCase = true)
        val hasLobby = hideLobby && text.any(Char::isDigit) && (text.contains('m') || text.contains('M'))
        if (!hidesName && !hasLobby) return emptyList()
        return buildList {
            if (hidesName) {
                val shown = aliasColor.replace(alias, CODE_PREFIX.toString())
                var at = text.indexOf(name, ignoreCase = true)
                while (at >= 0) {
                    add(Edit(at until at + name.length, shown))
                    at = text.indexOf(name, at + name.length, ignoreCase = true)
                }
            }
            if (hasLobby) lobbyRanges(text).forEach { add(Edit(it, HIDDEN)) }
        }
    }

    fun profileIds(text: String): List<Edit> = profileId.findAll(text).map { Edit(it.range, HIDDEN) }.toList()

    fun guildNames(text: String): List<Edit> = guildName.findAll(text).map { Edit(it.range, HIDDEN_GUILD) }.toList()

    fun socialNames(text: String): Set<String> = buildSet {
        if ("Friends (Page" in text) friendLine.findAll(text).forEach { add(it.groupValues[1]) }
        if ('●' in text) guildMember.findAll(text).forEach { add(it.groupValues[1]) }
        if (" > " in text) socialLine.findAll(text).forEach { add(it.groupValues[1]) }
    }

    fun nameEdits(text: String, aliases: Map<String, String>): List<Edit> = aliases.flatMap { (name, alias) ->
        Regex("""(?<!\w)${Regex.escape(name)}(?!\w)""").findAll(text).map { Edit(it.range, alias) }
    }

    private fun lobbyRanges(text: String): List<IntRange> {
        val plain = StringBuilder(text.length)
        val positions = IntArray(text.length)
        var index = 0
        while (index < text.length) {
            val char = text[index]
            if (char == CODE_PREFIX) {
                index += 2
                continue
            }
            if (char in ' '..'~') {
                positions[plain.length] = index
                plain.append(char)
            }
            index++
        }
        return lobby.findAll(plain).map { positions[it.range.first]..positions[it.range.last] }.toList()
    }

    private fun activeCodes(text: String, end: Int): String {
        var active = ""
        var index = text.indexOf(CODE_PREFIX)
        while (index in 0 until end - 1) {
            active = when (val code = text[index + 1].lowercaseChar()) {
                'r' -> ""
                in 'k'..'o' -> "$active$CODE_PREFIX$code"
                else -> "$CODE_PREFIX$code"
            }
            index = text.indexOf(CODE_PREFIX, index + 2)
        }
        return active
    }
}
