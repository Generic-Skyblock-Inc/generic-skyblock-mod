package dev.gsm.core.skyblock

import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ScoreboardUpdateEvent
import dev.gsm.core.event.TabListUpdateEvent
import dev.gsm.core.hypixel.HypixelLocation
import dev.gsm.util.cleanText
import dev.gsm.util.nowMs

class SkyBlockState {
    var onHypixel = false
        private set
    var inSkyBlock = false
        private set
    var island = SkyBlockIsland.UNKNOWN
        private set
    var area: String? = null
        private set
    var dungeonFloor: String? = null
        private set
    var purse: Double? = null
        private set
    var bits: Long? = null
        private set
    var health: Int? = null
        private set
    var maxHealth: Int? = null
        private set
    var defense: Int? = null
        private set
    var mana: Int? = null
        private set
    var maxMana: Int? = null
        private set
    var overflowMana: Int? = null
        private set
    var secrets: ActionbarParser.Secrets? = null
        private set
    var scoreboardLines: List<String> = emptyList()
        private set
    var tabLines: List<String> = emptyList()
        private set
    var cold: Int? = null
        private set
    var commissions: Map<String, String> = emptyMap()
        private set
    var hypixelLocation: HypixelLocation? = null
        private set

    private var scoreboardTitle = ""
    private var scoreboardObjective: String? = null
    private var chatCold: Int? = null
    private var healthSeenAt = 0L
    private var defenseSeenAt = 0L
    private var manaSeenAt = 0L
    private var overflowSeenAt = 0L
    private var secretsSeenAt = 0L
    private var tabCommissions: Map<String, String> = emptyMap()
    private val completedCommissions = linkedSetOf<String>()

    internal fun onText(scoreboard: ScoreboardUpdateEvent, tab: TabListUpdateEvent, objectiveName: String? = null) {
        val tabChanged = tab.lines != tabLines
        val previousSidebarCold = if (chatCold == null) null else scoreboardLines.firstNotNullOfOrNull(::readCold)
        val previousTabCold = if (chatCold == null) null else tabLines.firstNotNullOfOrNull(::readCold)
        val oldIsland = island
        val wasInSkyBlock = inSkyBlock
        scoreboardTitle = scoreboard.title
        scoreboardObjective = objectiveName
        scoreboardLines = scoreboard.lines
        tabLines = tab.lines
        refreshLocation()
        if (!inSkyBlock) return

        purse = scoreboardLines.firstNotNullOfOrNull { CurrencyLines.purse(cleanText(it)) }
        bits = scoreboardLines.firstNotNullOfOrNull(::readBits) ?: tabLines.firstNotNullOfOrNull(::readBits)
        val reportedCold = scoreboardLines.firstNotNullOfOrNull(::readCold)
            ?.takeIf { chatCold == null || it != previousSidebarCold }
            ?: tabLines.firstNotNullOfOrNull(::readCold)?.takeIf { chatCold == null || it != previousTabCold }
        if (reportedCold != null) chatCold = null
        cold = reportedCold ?: chatCold
        if (wasInSkyBlock && !tabChanged && oldIsland == island) return

        val heading = tabLines.indexOfFirst { it.trim() == "Commissions:" }
        tabCommissions = if (heading == -1) emptyMap() else buildMap {
            for (index in heading + 1 until minOf(tabLines.size, heading + 9)) {
                val row = commissionRow.matchEntire(tabLines[index].trim()) ?: break
                put(row.groupValues[1], row.groupValues[2])
            }
        }
        completedCommissions.removeAll { completed ->
            tabCommissions.any { (name, progress) -> name.equals(completed, ignoreCase = true) && progress.equals("DONE", true) }
        }
        refreshCommissions()
    }

    internal fun onHypixelLocation(location: HypixelLocation) {
        onHypixel = true
        hypixelLocation = location
    }

    internal fun onChat(event: ChatMessageEvent, time: Long = nowMs()) {
        if (!inSkyBlock) return
        if (!event.actionbar) {
            commissionCompleted.find(event.plain)?.groupValues?.get(1)?.trim()?.takeIf(String::isNotEmpty)?.let {
                completedCommissions.add(it)
                refreshCommissions()
            }
            val resetCold = if (freezeDeath.matches(event.plain)) 0
                else campfire.find(event.plain)?.groupValues?.get(1)?.toIntOrNull()
            if (resetCold != null) {
                chatCold = resetCold
                cold = resetCold
            }
            return
        }

        val stats = ActionbarParser.parse(event.plain)
        if (stats.health != null && stats.maxHealth != null) {
            health = stats.health
            maxHealth = stats.maxHealth
            healthSeenAt = time
        }
        if (stats.defense != null) {
            defense = stats.defense
            defenseSeenAt = time
        }
        if (stats.mana != null && stats.maxMana != null) {
            mana = stats.mana
            maxMana = stats.maxMana
            manaSeenAt = time
        }
        if (stats.mana != null || stats.overflowMana != null) {
            overflowMana = stats.overflowMana ?: 0
            overflowSeenAt = time
        }
        if (stats.secrets != null) {
            secrets = stats.secrets
            secretsSeenAt = time
        }
    }

    internal fun expireActionbarStats(time: Long = nowMs()) {
        if (time - healthSeenAt > 5_000) {
            health = null
            maxHealth = null
        }
        if (time - defenseSeenAt > 5_000) defense = null
        if (time - manaSeenAt > 5_000) {
            mana = null
            maxMana = null
        }
        if (time - overflowSeenAt > 5_000) overflowMana = null
        if (time - secretsSeenAt > 5_000) secrets = null
    }

    internal fun reset(hypixel: Boolean = false) {
        onHypixel = hypixel
        inSkyBlock = false
        hypixelLocation = null
        scoreboardTitle = ""
        scoreboardObjective = null
        scoreboardLines = emptyList()
        tabLines = emptyList()
        clearSkyBlock()
    }

    private fun refreshLocation() {
        val wasInSkyBlock = inSkyBlock
        val server = hypixelLocation
        inSkyBlock = onHypixel && (server?.inSkyBlock ?: (scoreboardObjective == SKYBLOCK_OBJECTIVE ||
            skyBlockTitle.containsMatchIn(cleanText(scoreboardTitle))))
        if (!inSkyBlock) {
            if (wasInSkyBlock) clearSkyBlock()
            return
        }
        val location = SkyBlockIsland.location(scoreboardLines, tabLines)
        val nextIsland = HypixelIslandModes.resolve(server?.mode, location.island)
        if (island != nextIsland) {
            chatCold = null
            cold = null
            tabCommissions = emptyMap()
            completedCommissions.clear()
            commissions = emptyMap()
            secrets = null
        }
        island = nextIsland
        area = location.area
        dungeonFloor = location.floor
    }

    private fun clearSkyBlock() {
        island = SkyBlockIsland.UNKNOWN
        area = null
        dungeonFloor = null
        purse = null
        bits = null
        health = null
        maxHealth = null
        defense = null
        mana = null
        maxMana = null
        overflowMana = null
        secrets = null
        cold = null
        chatCold = null
        tabCommissions = emptyMap()
        completedCommissions.clear()
        commissions = emptyMap()
    }

    private fun readBits(line: String): Long? = CurrencyLines.bits(cleanText(line))

    private fun readCold(line: String): Int? = sidebarCold.find(line)?.groupValues?.get(1)?.toIntOrNull()

    private fun refreshCommissions() {
        commissions = buildMap {
            putAll(tabCommissions)
            for (completed in completedCommissions) {
                val name = tabCommissions.keys.firstOrNull { it.equals(completed, true) } ?: completed
                put(name, "DONE")
            }
        }
    }

    private companion object {
        const val SKYBLOCK_OBJECTIVE = "SBScoreboard"
        val skyBlockTitle = Regex("""^SKYBLOCK\b""", RegexOption.IGNORE_CASE)
        val sidebarCold = Regex("""^\s*Cold:\s*([+-]?\d+)""")
        val commissionRow = Regex("""([^:]+):\s*(DONE|[\d,.]+%)""", RegexOption.IGNORE_CASE)
        val commissionCompleted = Regex("""^\s*([\p{L}\d '’-]+?)\s+Commission Complete!""", RegexOption.IGNORE_CASE)
        val freezeDeath = Regex("""\s*(?:☠\s*)?You froze to death\.\s*""")
        val campfire = Regex("""The warmth of the campfire reduced your .*?Cold\s+to\s+([+-]?\d+)""")
    }
}
