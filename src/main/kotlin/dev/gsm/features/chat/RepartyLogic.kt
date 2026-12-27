package dev.gsm.features.chat

import dev.gsm.util.ClientFeedback
import dev.gsm.util.isChatSeparator
import dev.gsm.util.stripFormatting

internal object RepartyLogic {
    const val LIST_TIMEOUT_MS = 5_000L
    const val DISBAND_TIMEOUT_MS = 5_000L
    const val LIST_SETTLE_MS = 250L
    const val COMMAND_DELAY_MS = 600L

    enum class Section { LEADER, MODERATORS, MEMBERS }

    data class MemberEntry(val name: String, val offline: Boolean)

    data class ParsedListLine(val entries: List<MemberEntry>, val valid: Boolean)

    private val headerPattern = Regex("""^Party Members \((\d+)\)$""")
    private val leaderPattern = Regex("""^Party Leader:\s*(.+)$""")
    private val moderatorsPattern = Regex("""^Party Moderators:\s*(.+)$""")
    private val membersPattern = Regex("""^Party Members:\s*(.+)$""")
    private val entryPattern = Regex("""^(?:\[[^]]+]\s*)?([A-Za-z0-9_]{1,16})$""")
    private val notInPartyPattern = Regex("""^You are not (?:currently )?in a party[.!]?.*$""")
    private val leaderDisbandPattern = Regex("""^(?:\[[^]]+]\s*)?([A-Za-z0-9_]{1,16}) has disbanded the party[.!]$""")
    private val otherDisbandPattern = Regex("""^(?:Your party has been disbanded[.!]|The party was disbanded(?: .+)?[.!])$""")

    fun parseHeaderCount(cleanLine: String): Int? = headerPattern.matchEntire(cleanLine)?.groupValues?.get(1)?.toIntOrNull()

    fun isNotInParty(cleanLine: String): Boolean = notInPartyPattern.matches(cleanLine)

    fun isDisbanded(cleanLine: String, ownName: String): Boolean {
        if (otherDisbandPattern.matches(cleanLine)) return true
        val disbander = leaderDisbandPattern.matchEntire(cleanLine)?.groupValues?.get(1) ?: return false
        return disbander.equals(ownName, ignoreCase = true)
    }

    fun section(formattedLine: String): Pair<Section, String>? {
        val clean = stripFormatting(formattedLine).trim()
        return when {
            leaderPattern.matches(clean) -> Section.LEADER to afterColon(formattedLine)
            moderatorsPattern.matches(clean) -> Section.MODERATORS to afterColon(formattedLine)
            membersPattern.matches(clean) -> Section.MEMBERS to afterColon(formattedLine)
            else -> null
        }
    }

    fun parseEntries(formattedValues: String): ParsedListLine {
        val entries = mutableListOf<MemberEntry>()
        val buffer = StringBuilder()
        var color: Char? = null
        var index = 0
        while (index < formattedValues.length) {
            val ch = formattedValues[index]
            if (ch == '§' && index + 1 < formattedValues.length) {
                val code = formattedValues[index + 1].lowercaseChar()
                when {
                    code in COLOR_CODES -> color = code
                    code == 'r' -> color = null
                }
                index += 2
                continue
            }
            if (ch == '●') {
                val token = buffer.toString().trim()
                buffer.setLength(0)
                val name = entryPattern.matchEntire(token)?.groupValues?.get(1) ?: return ParsedListLine(emptyList(), valid = false)
                entries += MemberEntry(name, offline = color == 'c' || color == '4')
                index++
                continue
            }
            buffer.append(ch)
            index++
        }
        if (buffer.toString().trim().isNotEmpty()) return ParsedListLine(emptyList(), valid = false)
        return ParsedListLine(entries, valid = entries.isNotEmpty())
    }

    private fun afterColon(formattedLine: String): String {
        val index = formattedLine.indexOf(':')
        return if (index < 0) "" else formattedLine.substring(index + 1)
    }

    private const val COLOR_CODES = "0123456789abcdef"
}

internal class RepartySession(
    private val listTimeoutMs: Long = RepartyLogic.LIST_TIMEOUT_MS,
    private val disbandTimeoutMs: Long = RepartyLogic.DISBAND_TIMEOUT_MS,
    private val listSettleMs: Long = RepartyLogic.LIST_SETTLE_MS,
    private val commandDelayMs: Long = RepartyLogic.COMMAND_DELAY_MS,
) {
    data class Outcome(
        val commands: List<String> = emptyList(),
        val message: String? = null,
        val error: String? = null,
    )

    enum class Phase { IDLE, WAITING_FOR_LIST, WAITING_TO_DISBAND, WAITING_FOR_DISBAND, INVITING }

    var phase: Phase = Phase.IDLE
        private set

    private var ownName: String = ""
    private var deadlineMs: Long = 0L
    private var nextCommandAtMs: Long = 0L
    private var settleAtMs: Long? = null

    private var readingList = false
    private var expectedTotal: Int? = null
    private var leader: String? = null
    private var parsedCount = 0
    private var parseFailed = false
    private val invitees = mutableListOf<String>()
    private val seenInvitees = hashSetOf<String>()
    private var invitedCount = 0

    val isActive: Boolean get() = phase != Phase.IDLE

    fun start(playerName: String, nowMs: Long): Outcome {
        if (playerName.isBlank()) return Outcome(error = "could not start reparty")
        if (phase != Phase.IDLE) return Outcome(error = "reparty already in progress")
        resetState()
        ownName = playerName
        phase = Phase.WAITING_FOR_LIST
        deadlineMs = nowMs + listTimeoutMs
        return Outcome(commands = listOf("party list"))
    }

    fun onChat(formattedMessage: String, nowMs: Long): Outcome {
        if (phase == Phase.IDLE) return Outcome()
        for (rawLine in formattedMessage.split('\n')) {
            val outcome = onLine(rawLine.trimEnd('\r'), nowMs)
            if (outcome.commands.isNotEmpty() || outcome.message != null || outcome.error != null) return outcome
            if (phase == Phase.IDLE) return Outcome()
        }
        return Outcome()
    }

    fun tick(nowMs: Long): Outcome = when (phase) {
        Phase.IDLE -> Outcome()
        Phase.WAITING_FOR_LIST -> {
            val settle = settleAtMs
            when {
                settle != null && nowMs >= settle -> finalizeList(nowMs)
                nowMs >= deadlineMs -> abort("reparty timed out waiting for party list")
                else -> Outcome()
            }
        }
        Phase.WAITING_TO_DISBAND -> {
            if (nowMs < nextCommandAtMs) Outcome()
            else {
                phase = Phase.WAITING_FOR_DISBAND
                deadlineMs = nowMs + disbandTimeoutMs
                Outcome(commands = listOf("party disband"))
            }
        }
        Phase.WAITING_FOR_DISBAND -> {
            if (nowMs >= deadlineMs) abort("reparty timed out waiting for disband") else Outcome()
        }
        Phase.INVITING -> {
            if (nowMs < nextCommandAtMs) Outcome()
            else if (invitees.isEmpty()) {
                val count = invitedCount
                reset()
                Outcome(message = doneMessage(count))
            } else {
                val target = invitees.removeAt(0)
                invitedCount++
                if (invitees.isEmpty()) {
                    val count = invitedCount
                    reset()
                    Outcome(commands = listOf("party invite $target"), message = doneMessage(count))
                } else {
                    nextCommandAtMs = nowMs + commandDelayMs
                    Outcome(commands = listOf("party invite $target"))
                }
            }
        }
    }

    fun reset() {
        phase = Phase.IDLE
        ownName = ""
        resetState()
    }

    private fun onLine(formattedLine: String, nowMs: Long): Outcome {
        val clean = stripFormatting(formattedLine).trim()
        if (clean.isEmpty() || clean.startsWith(ClientFeedback.CHAT_PREFIX)) return Outcome()
        return when (phase) {
            Phase.WAITING_FOR_LIST -> onListLine(formattedLine, clean, nowMs)
            Phase.WAITING_FOR_DISBAND -> onDisbandLine(clean, nowMs)
            else -> Outcome()
        }
    }

    private fun onListLine(formattedLine: String, clean: String, nowMs: Long): Outcome {
        if (RepartyLogic.isNotInParty(clean)) return abort("not in a party")
        if (!readingList) {
            val total = RepartyLogic.parseHeaderCount(clean) ?: return Outcome()
            readingList = true
            expectedTotal = total
            return Outcome()
        }
        if (isChatSeparator(clean)) return finalizeList(nowMs)
        val (section, values) = RepartyLogic.section(formattedLine) ?: return Outcome()
        val parsed = RepartyLogic.parseEntries(values)
        if (!parsed.valid) {
            parseFailed = true
            return Outcome()
        }
        when (section) {
            RepartyLogic.Section.LEADER -> {
                if (leader != null || parsed.entries.size != 1) {
                    parseFailed = true
                    return Outcome()
                }
                leader = parsed.entries.single().name
                parsedCount += 1
            }
            RepartyLogic.Section.MODERATORS, RepartyLogic.Section.MEMBERS -> {
                for (entry in parsed.entries) {
                    parsedCount += 1
                    if (!entry.offline && !entry.name.equals(ownName, ignoreCase = true) && seenInvitees.add(entry.name.lowercase())) {
                        invitees += entry.name
                    }
                }
            }
        }
        val expected = expectedTotal
        settleAtMs = if (!parseFailed && leader != null && expected != null && parsedCount == expected) nowMs + listSettleMs else null
        return Outcome()
    }

    private fun finalizeList(nowMs: Long): Outcome {
        val partyLeader = leader
        val expected = expectedTotal
        if (parseFailed || partyLeader == null || expected == null || parsedCount != expected) {
            return abort("could not read party list")
        }
        if (!partyLeader.equals(ownName, ignoreCase = true)) {
            return abort("you are not the party leader")
        }
        if (expected <= 1) {
            return abort("no other party members to invite")
        }
        if (invitees.isEmpty()) {
            return abort("no online party members to invite")
        }
        phase = Phase.WAITING_TO_DISBAND
        nextCommandAtMs = nowMs + commandDelayMs
        return Outcome()
    }

    private fun onDisbandLine(clean: String, nowMs: Long): Outcome {
        if (RepartyLogic.isNotInParty(clean)) return abort("not in a party")
        if (!RepartyLogic.isDisbanded(clean, ownName)) return Outcome()
        phase = Phase.INVITING
        nextCommandAtMs = nowMs + commandDelayMs
        return Outcome()
    }

    private fun abort(error: String): Outcome {
        reset()
        return Outcome(error = error)
    }

    private fun resetState() {
        deadlineMs = 0L
        nextCommandAtMs = 0L
        settleAtMs = null
        readingList = false
        expectedTotal = null
        leader = null
        parsedCount = 0
        parseFailed = false
        invitees.clear()
        seenInvitees.clear()
        invitedCount = 0
    }

    private fun doneMessage(count: Int): String =
        if (count == 1) "reparty invited 1 player" else "reparty invited $count players"
}
