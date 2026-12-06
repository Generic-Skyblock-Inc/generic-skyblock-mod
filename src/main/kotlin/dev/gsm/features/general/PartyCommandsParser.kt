package dev.gsm.features.general

import dev.gsm.util.stripFormatting

internal object PartyCommandsParser {
    data class Message(val sender: String, val body: String)

    enum class Kind(val help: String, vararg val aliases: String) {
        DOWNTIME("dt [reason]", "dt", "downtime"),
        COORDINATES("coords", "coords", "c"),
        PING("ping", "ping"),
        FPS("fps", "fps"),
        HELP("help", "help"),
        FISHING_STATS("since, streak, sc, drop", "since", "streak", "sc", "drop"),
    }

    sealed interface Action {
        data class Downtime(val reason: String) : Action
        data object Coordinates : Action
        data object Ping : Action
        data object Fps : Action
        data object Help : Action
        data class FishingStat(val kind: String) : Action
    }

    data class Request(val sender: String, val kind: Kind, val action: Action)

    private val party = Regex("""Party > (?:\[[^]]*]\s*)?(\w{1,16})(?: [ቾ⚒])?: ?(.+)""")
    private val username = Regex("""\w{1,16}""")
    private val aliases = Kind.entries.flatMap { kind -> kind.aliases.map { it to kind } }.toMap()
    private const val MEMBER = """(?:\[[^]]+]\s*)?(\w{1,16})(?: [ቾ⚒])?"""
    private val partyReset = Regex(listOf(
        """You (?:left|have left) the party[.!]""",
        """You (?:were|have been) (?:kicked|removed) from the party(?: by $MEMBER)?[.!]""",
        """You are not currently in a party[.!]""",
        """Your party has been disbanded[.!]|The party was disbanded(?: because .+)?[.!]|$MEMBER has disbanded the party[.!]""",
        """You (?:joined|have joined) $MEMBER['’]s party[.!]""",
        """The party was transferred to $MEMBER(?: (?:by|because) .+)?[.!]?""",
        """$MEMBER (?:has been|was) promoted to Party Leader[.!]?|You are now the party leader[.!]""",
    ).joinToString("|"))
    private val memberLeft = Regex(
        """$MEMBER (?:(?:has )?left the party|(?:has been|was) (?:removed from (?:the|your) party(?: because .+)?|kicked from the party))[.!]""",
    )

    fun parse(line: String): Message? {
        if (line.any(::invalidCommandCharacter)) return null
        val match = party.matchEntire(line.trim()) ?: return null
        return Message(match.groupValues[1], match.groupValues[2])
    }

    fun request(message: Message, prefix: String, ownName: String): Request? {
        if (message.sender.equals(ownName, ignoreCase = true) || !username.matches(message.sender)) return null
        if (prefix.isEmpty() || prefix.any { it.isWhitespace() || invalidCommandCharacter(it) }) return null
        if (message.body.any(::invalidCommandCharacter) || !message.body.startsWith(prefix)) return null
        val command = message.body.removePrefix(prefix).trim()
        val alias = command.substringBefore(' ').lowercase()
        val argument = command.substringAfter(' ', "").trim()
        val kind = aliases[alias] ?: return null
        if (argument.isNotEmpty() && kind != Kind.DOWNTIME) return null
        val action = when (kind) {
            Kind.DOWNTIME -> Action.Downtime(argument)
            Kind.COORDINATES -> Action.Coordinates
            Kind.PING -> Action.Ping
            Kind.FPS -> Action.Fps
            Kind.HELP -> Action.Help
            Kind.FISHING_STATS -> Action.FishingStat(alias)
        }
        return Request(message.sender, kind, action)
    }

    class DowntimeRequests {
        private val requests = linkedMapOf<String, String>()

        fun add(sender: String, reason: String): String {
            val details = if (reason.isBlank()) sender else "$sender ($reason)"
            requests[sender.lowercase()] = details
            return details
        }

        fun updateParty(line: String) {
            if (requests.isEmpty()) return
            val message = stripFormatting(line).trim()
            if (partyReset.matches(message)) {
                clear()
                return
            }
            val departed = memberLeft.matchEntire(message)?.groupValues?.get(1) ?: return
            requests.remove(departed.lowercase())
        }

        fun hasPending(): Boolean = requests.isNotEmpty()

        fun takeReminder(): String? =
            requests.values.takeIf { it.isNotEmpty() }?.joinToString(", ").also { clear() }

        fun clear() = requests.clear()
    }

    private fun invalidCommandCharacter(char: Char): Boolean = char == '§' || char.isISOControl() || char == '\u2028' || char == '\u2029'
}

internal class ChatCooldown {
    private var lastUse: Long? = null

    fun tryAcquire(now: Long, intervalMs: Long): Boolean {
        if (lastUse?.let { now - it < intervalMs } == true) return false
        lastUse = now
        return true
    }

    fun reset() {
        lastUse = null
    }
}
