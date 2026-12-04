package dev.gsm.features.crimson

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.stripFormatting
import java.util.Locale

internal object MatriarchPearls {
    const val AREA = "Belly of the Beast"
    const val MAX_PEARLS = 3

    fun <T> route(pearls: Collection<T>, height: (T) -> Double): List<T> = pearls.sortedBy(height).take(MAX_PEARLS)
}

internal class AshfangTimers {
    private var frozenUntilMs: Long? = null
    private var lastSpawnMs: Long? = null

    fun onChat(raw: String, nowMs: Long): Boolean {
        if (!cryogenicBlast.matches(stripFormatting(raw).trim())) return false
        frozenUntilMs = nowMs + FREEZE_MS
        return true
    }

    fun onFollowerSeen(nowMs: Long) {
        val last = lastSpawnMs
        if (last == null || nowMs - last >= SPAWN_DEBOUNCE_MS) lastSpawnMs = nowMs
    }

    fun onAshfangGone() {
        lastSpawnMs = null
    }

    fun freezeRemainingMs(nowMs: Long): Long = frozenUntilMs?.let { (it - nowMs).coerceAtLeast(0) } ?: 0

    fun resetRemainingMs(nowMs: Long): Long? = lastSpawnMs?.let { (it + RESET_MS - nowMs).coerceAtLeast(0) }

    fun hudLines(nowMs: Long, showFreeze: Boolean, showReset: Boolean): List<HudLine> = buildList {
        val freeze = freezeRemainingMs(nowMs)
        if (showFreeze && freeze > 0) add(freezeLine(freeze))
        val reset = resetRemainingMs(nowMs)
        if (showReset && reset != null) add(resetLine(reset))
    }

    fun clear() {
        frozenUntilMs = null
        lastSpawnMs = null
    }

    companion object {
        const val FREEZE_MS = 3_000L
        const val RESET_MS = 46_100L
        const val SPAWN_DEBOUNCE_MS = 10_000L
        private val cryogenicBlast = Regex("""Ashfang Follower's Cryogenic Blast hit you for [\d,.]+ damage!""")

        fun isAshfangMob(name: String): Boolean = "Ashfang " in stripFormatting(name)

        fun freezeLine(remainingMs: Long): HudLine = HudText.line("Ashfang freeze", "${seconds(remainingMs)}s", HudText.BAD)

        fun resetLine(remainingMs: Long): HudLine =
            if (remainingMs > 0) HudText.line("Ashfang reset", "${seconds(remainingMs)}s", HudText.AQUA)
            else HudText.line("Ashfang reset", "now", HudText.WARN)

        private fun seconds(ms: Long): String = String.format(Locale.ROOT, "%.1f", ms / 1000.0)
    }
}

internal class ReputationTracker {
    enum class Faction(val label: String, val color: Int) { BARBARIAN("Barbarian", HudText.RED), MAGE("Mage", MAGE_COLOR) }

    enum class Status(val label: String, val color: Int) { ACCEPTED("todo", HudText.WARN), READY("ready", HudText.GOOD) }

    enum class Category { DOJO, RESCUE, OTHER }

    data class Quest(val name: String, val amount: Int, val status: Status) {
        val category: Category
            get() = when {
                " Rank " in name -> Category.DOJO
                name.equals("Rescue Mission", ignoreCase = true) -> Category.RESCUE
                else -> Category.OTHER
            }
    }

    var faction: Faction? = null
        private set
    var reputation: String? = null
        private set
    var quests: List<Quest> = emptyList()
        private set
    var questWidgetFound = false
        private set

    private val completedByChat = mutableSetOf<Category>()

    fun updateTab(lines: List<String>) {
        var expectReputation = false
        var inQuests = false
        val found = mutableListOf<Quest>()
        var widget = false
        for (raw in lines) {
            val line = stripFormatting(raw).trim()
            if (expectReputation) {
                expectReputation = false
                reputationValue.matchEntire(line)?.let { reputation = it.groupValues[1] }
            }
            val header = reputationHeader.matchEntire(line)
            when {
                header != null -> {
                    val next = Faction.valueOf(header.groupValues[1].uppercase())
                    if (next != faction) {
                        reputation = null
                        completedByChat.clear()
                    }
                    faction = next
                    expectReputation = true
                    inQuests = false
                }
                factionQuests.matches(line) -> {
                    widget = true
                    inQuests = true
                }
                inQuests -> {
                    val match = questLine.matchEntire(line)
                    if (match == null) {
                        inQuests = false
                    } else {
                        val (mark, name, amount) = match.destructured
                        val status = if (mark == "✔") Status.READY else Status.ACCEPTED
                        found += Quest(name.trim(), amount.toIntOrNull() ?: 1, status)
                    }
                }
            }
        }
        questWidgetFound = widget
        if (widget) completedByChat.retainAll(found.mapTo(mutableSetOf(), Quest::category))
        quests = found.map { quest ->
            if (quest.status == Status.ACCEPTED && quest.category in completedByChat) quest.copy(status = Status.READY) else quest
        }
    }

    fun onChat(raw: String): Boolean {
        val type = questCompleted.matchEntire(stripFormatting(raw).trim())?.groupValues?.get(1)?.lowercase() ?: return false
        val category = when (type) {
            "dojo" -> Category.DOJO
            "rescue" -> Category.RESCUE
            else -> return false
        }
        completedByChat += category
        quests = quests.map { if (it.category == category) it.copy(status = Status.READY) else it }
        return true
    }

    fun hudLines(hideReady: Boolean = false): List<HudLine> = buildList {
        val current = faction
        val rep = reputation
        if (current != null && rep != null) {
            add(HudLine(listOf(HudSpan("${current.label} ", current.color), HudSpan("Reputation: ", HudText.LABEL), HudSpan(rep, HudText.COINS))))
        }
        if (!questWidgetFound) {
            if (current != null) add(HudLine(listOf(HudSpan("Enable the Faction Quests tab widget", HudText.WARN))))
            return@buildList
        }
        val ready = quests.count { it.status == Status.READY }
        add(HudText.line("Quests ready", "$ready/$DAILY_QUESTS", HudText.progressColor(ready, DAILY_QUESTS)))
        for (quest in quests) {
            if (hideReady && quest.status == Status.READY) continue
            val name = if (quest.amount > 1) "${quest.name} x${quest.amount}" else quest.name
            add(HudLine(listOf(HudSpan("$name: ", HudText.VALUE), HudSpan(quest.status.label, quest.status.color))))
        }
    }

    fun reset() {
        faction = null
        reputation = null
        quests = emptyList()
        questWidgetFound = false
        completedByChat.clear()
    }

    private companion object {
        const val DAILY_QUESTS = 5
        const val MAGE_COLOR = 0xFFFF55FF.toInt()
        val reputationHeader = Regex("""(Barbarian|Mage) Reputation:""")
        val reputationValue = Regex("""(\d[\d,]*)""")
        val factionQuests = Regex("""Faction Quests:.*""", RegexOption.IGNORE_CASE)
        val questLine = Regex("""([✖✔])\s+(.+?)(?:\s+x(\d+))?""")
        val questCompleted = Regex("""You completed your (\w+) quest! Visit the Town Board to claim the rewards.*""")
    }
}
