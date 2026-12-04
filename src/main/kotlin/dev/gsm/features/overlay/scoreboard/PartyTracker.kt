package dev.gsm.features.overlay.scoreboard

import dev.gsm.util.stripFormatting

internal class PartyTracker {
    data class Party(val leader: String?, val members: List<String>)

    private class Rule(val pattern: Regex, val handle: (name: String, ownName: String) -> Unit)

    private var leader: String? = null
    private val members = linkedSetOf<String>()

    var party: Party? = null
        private set

    private val rules: List<Rule> = buildList {
        disbands.forEach { add(Rule(it) { _, _ -> clearParty() }) }
        add(Rule(Regex("""You have joined $MEMBER['’]s? party!""")) { host, own ->
            clearParty()
            leader = host
            members += host
            members += own
        })
        add(Rule(Regex("""You'll be partying with: (.+)""")) { list, own ->
            if (members.isEmpty()) members += own
            members += names(list, ',')
        })
        add(Rule(Regex("""(?:Party Finder > )?$MEMBER joined the (?:party\.|dungeon group!.*|group! \(Combat Level \d+\))""")) { name, own ->
            if (members.isEmpty()) {
                leader = own
                members += own
            }
            members += name
        })
        leaves.forEach { add(Rule(it) { name, _ -> removeMember(name) }) }
        add(Rule(Regex("""The party was transferred to $MEMBER (?:by|because) .+""")) { name, _ -> leader = name })
        add(Rule(Regex("""(?:\[[^]]+]\s*)?\w{1,16} has promoted $MEMBER to Party Leader""")) { name, _ -> leader = name })
        add(Rule(Regex("""Party Members \(\d+\)""")) { _, _ -> clearParty() })
        add(Rule(Regex("""Party Leader: (.+)""")) { list, _ ->
            names(list, '●').firstOrNull()?.let {
                leader = it
                members += it
            }
        })
        add(Rule(Regex("""Party (?:Moderators|Members): (.+)""")) { list, _ -> members += names(list, '●') })
    }

    fun onChat(raw: String, ownName: String) {
        val line = stripFormatting(raw).trim()
        for (rule in rules) {
            val match = rule.pattern.matchEntire(line) ?: continue
            rule.handle(match.groupValues.getOrElse(1) { "" }, ownName)
            publish()
            return
        }
    }

    fun reset() {
        clearParty()
        publish()
    }

    private fun removeMember(name: String) {
        members.removeIf { it.equals(name, ignoreCase = true) }
        if (leader.equals(name, ignoreCase = true)) leader = null
        if (members.size <= 1) clearParty()
    }

    private fun clearParty() {
        leader = null
        members.clear()
    }

    private fun publish() {
        party = if (members.isEmpty()) null else Party(leader, members.toList())
    }

    private fun names(list: String, separator: Char): List<String> =
        list.split(separator).mapNotNull { memberName.matchEntire(it.trim())?.groupValues?.get(1) }

    private companion object {
        const val MEMBER = """(?:\[[^]]+]\s*)?(\w{1,16})"""
        val memberName = Regex(MEMBER)
        val disbands = listOf(
            Regex("""You left the party\."""),
            Regex("""You have been kicked from the party by .+"""),
            Regex("""The party was disbanded .+"""),
            Regex("""(?:\[[^]]+]\s*)?\w{1,16} has disbanded the party!"""),
            Regex("""You are not (?:currently )?in a party.*"""),
        )
        val leaves = listOf(
            Regex("""$MEMBER has left the party\."""),
            Regex("""$MEMBER has been removed from the party\."""),
            Regex("""$MEMBER was removed from your party because they disconnected\."""),
            Regex("""Kicked $MEMBER because they were offline\."""),
        )
    }
}
