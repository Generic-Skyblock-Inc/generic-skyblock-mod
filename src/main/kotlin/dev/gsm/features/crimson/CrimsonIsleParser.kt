package dev.gsm.features.crimson

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.formatDuration
import dev.gsm.util.stripFormatting

internal class CrimsonIsleParser {
    enum class Tier(val label: String) {
        BRONZE("Bronze"), SILVER("Silver"), GOLD("Gold"), DIAMOND("Diamond"),
    }

    enum class Boss(val label: String, val respawnAfterDefeatMs: Long?) {
        MAGE_OUTLAW("Mage Outlaw", 120_000L),
        BARBARIAN_DUKE_X("Barbarian Duke X", 120_000L),
        BLADESOUL("Bladesoul", 120_000L),
        ASHFANG("Ashfang", 120_000L),
        MAGMA_BOSS("Magma Boss", null),
    }

    enum class BossPhase(val label: String, val color: Int) {
        SPAWNING("Spawning", HudText.WARN), SPAWNED("Spawned", HudText.GOOD), RISING("Rising", HudText.WARN),
        AWAKENING("Awakening", HudText.WARN), DEFEATED("Defeated", HudText.MUTED),
    }

    sealed interface ChatNotice {
        data object Vanquisher : ChatNotice
        data class TrophyCatch(val name: String, val tier: Tier, val isNew: Boolean, val isFrog: Boolean = false) : ChatNotice
        data class BossUpdate(val boss: Boss, val phase: BossPhase) : ChatNotice
    }

    private sealed interface BossState {
        data class Announced(val phase: BossPhase) : BossState
        data class Respawning(val atMs: Long) : BossState
    }

    private val tierCounts = mutableMapOf<Tier, Int>()
    private val fishNames = linkedMapOf<String, String>()
    private val bossStates = mutableMapOf<Boss, BossState>()

    val totalCatches: Int get() = tierCounts.values.sum()
    val uniqueFish: List<String> get() = fishNames.values.toList()
    var catchesSinceGoldenFishOrDiamond = 0
        private set
    var lastCatch: ChatNotice.TrophyCatch? = null
        private set
    var dailyHudLines = emptyList<HudLine>()
        private set

    fun catches(tier: Tier): Int = tierCounts[tier] ?: 0

    fun observeTrophyCatch(line: String, track: Boolean): ChatNotice.TrophyCatch? {
        val (kind, rawName, tierName, firstCatch) = trophyCatch.matchEntire(line)?.destructured ?: return null
        val name = whitespace.replace(rawName.trim(), " ")
        val tier = Tier.valueOf(tierName.uppercase())
        val catch = ChatNotice.TrophyCatch(name, tier, firstCatch.isNotEmpty(), kind.equals("FROG", ignoreCase = true))
        if (!track) return catch
        tierCounts[tier] = catches(tier) + 1
        fishNames.putIfAbsent(name.lowercase(), name)
        if (!catch.isFrog) {
            catchesSinceGoldenFishOrDiamond = if (tier == Tier.DIAMOND || name.equals("Golden Fish", ignoreCase = true)) {
                0
            } else {
                catchesSinceGoldenFishOrDiamond + 1
            }
        }
        lastCatch = catch
        return catch
    }

    fun observeChat(raw: String, nowMs: Long): ChatNotice? {
        val line = stripFormatting(raw).trim()
        if (line == "A Vanquisher is spawning nearby!") return ChatNotice.Vanquisher
        observeTrophyCatch(line, track = true)?.let { return it }

        val (bossName, action) = bossMessage.matchEntire(line)?.destructured ?: return null
        val boss = Boss.entries.first { it.label.equals(bossName, ignoreCase = true) }
        val phase = when (action.lowercase()) {
            "is spawning" -> BossPhase.SPAWNING
            "has spawned", "spawned" -> BossPhase.SPAWNED
            "down", "defeated", "is defeated", "was defeated", "has been defeated" -> BossPhase.DEFEATED
            else -> {
                if (boss != Boss.MAGMA_BOSS) return null
                when {
                    action.startsWith("is rising", ignoreCase = true) || action.startsWith("rises", ignoreCase = true) ->
                        BossPhase.RISING
                    action.equals("is awakening", ignoreCase = true) || action.equals("awakens", ignoreCase = true) ->
                        BossPhase.AWAKENING
                    action.equals("has awakened", ignoreCase = true) -> BossPhase.SPAWNED
                    else -> return null
                }
            }
        }
        val respawnDelay = boss.respawnAfterDefeatMs
        bossStates[boss] = if (phase == BossPhase.DEFEATED && respawnDelay != null) {
            BossState.Respawning(nowMs + respawnDelay)
        } else {
            BossState.Announced(phase)
        }
        return ChatNotice.BossUpdate(boss, phase)
    }

    fun bossHudLines(nowMs: Long): List<HudLine> = Boss.entries.mapNotNull { boss ->
        val (status, color) = when (val state = bossStates[boss]) {
            is BossState.Announced -> state.phase.label to state.phase.color
            is BossState.Respawning -> {
                val remaining = state.atMs - nowMs
                if (remaining > 0) "Respawn in ~${formatDuration(remaining + 999)}" to HudText.VALUE else "Respawn due" to HudText.WARN
            }
            null -> return@mapNotNull null
        }
        HudText.line(boss.label, status, color)
    }

    fun updateTab(lines: List<String>) {
        val quests = mutableListOf<String>()
        val reminders = linkedSetOf<String>()
        var factionSummary: String? = null
        var inFactionQuests = false
        for (raw in lines) {
            val plain = stripFormatting(raw)
            val line = whitespace.replace(plain.trim(), " ")
            val row = bullet.replaceFirst(line, "")
            val faction = factionHeader.matchEntire(row)
            val reminder = dailyStatus.matchEntire(row)
            when {
                faction != null -> {
                    factionSummary = faction.groupValues[1].ifBlank { null }
                    inFactionQuests = true
                }
                reminder != null -> {
                    val (subject, status) = reminder.destructured
                    if (status.isNotBlank()) {
                        val label = if (subject.contains("Matriarch", ignoreCase = true)) "Matriarch" else "Heavy Pearls"
                        reminders.add("$label: $status")
                    }
                }
                inFactionQuests && row.isNotEmpty() && (questType.containsMatchIn(row) || questProgress.matches(row) ||
                    (plain.firstOrNull()?.isWhitespace() == true || row != line) && !sectionHeader.matches(row)) -> {
                    quests.add(row)
                }
                else -> inFactionQuests = false
            }
        }
        dailyHudLines = buildList {
            if (factionSummary != null) add("Faction Quests: $factionSummary")
            else if (quests.isNotEmpty()) add("Faction Quests:")
            addAll(quests)
            addAll(reminders)
        }.map(::dailyLine)
    }

    private fun dailyLine(row: String): HudLine {
        val split = row.indexOf(": ")
        if (split > 0) {
            val value = row.substring(split + 2)
            return HudText.line(row.substring(0, split), value, dailyStatusColor(value))
        }
        if (row.endsWith(':')) return HudLine(listOf(HudSpan(row, HudText.LABEL)))
        val count = trailingCount.find(row) ?: return HudLine(listOf(HudSpan(row, HudText.VALUE)))
        return HudLine(listOf(
            HudSpan(row.substring(0, count.range.first), HudText.VALUE),
            HudSpan(count.value, dailyStatusColor(count.value)),
        ))
    }

    private fun dailyStatusColor(value: String): Int {
        count.find(value)?.let { match ->
            val (done, total) = match.destructured
            return HudText.progressColor(done.toInt(), total.toInt())
        }
        return if (finished.containsMatchIn(value)) HudText.GOOD else HudText.VALUE
    }

    fun clearWorld() {
        bossStates.clear()
        dailyHudLines = emptyList()
    }

    fun reset() {
        clearWorld()
        tierCounts.clear()
        fishNames.clear()
        catchesSinceGoldenFishOrDiamond = 0
        lastCatch = null
    }

    private companion object {
        val whitespace = Regex("\\s+")
        val trophyCatch = Regex(
            """(?:[\uE02A♔]\s*)?TROPHY (FISH|FROG)!\s+You caught\s+(?:an?\s+)?+([\p{L}\p{N}][\p{L}\p{N} '’_-]*?)\s+(BRONZE|SILVER|GOLD|DIAMOND)\s*[.!]?(?:\s*\((?:(NEW!|FIRST TIME)|x\d+)\)[.!]?)?""",
            RegexOption.IGNORE_CASE,
        )
        val bossNames = Boss.entries.joinToString("|") { Regex.escape(it.label) }
        val bossMessage = Regex(
            """(?:BEWARE\s*[-–:!]\s*)?(?:The )?($bossNames) (is spawning|(?:has )?spawned|down|(?:(?:has been|is|was) )?defeated|(?:is rising|rises)(?: from (?:the )?lava)?|is awakening|awakens|has awakened)[.!…]*""",
            RegexOption.IGNORE_CASE,
        )
        val bullet = Regex("""^[•▪➜-]\s*""")
        val factionHeader = Regex("""Faction Quests:\s*(.*)""", RegexOption.IGNORE_CASE)
        val dailyStatus = Regex("""(Heavy Pearls?|(?:The )?Matriarch)(?:\s*[:–-]\s*|\s+)([^:–-].*)""", RegexOption.IGNORE_CASE)
        val questType = Regex("""^(?:Battle|Boss|Dojo|Fetch|Fishing|Rescue)(?=\s|:)""", RegexOption.IGNORE_CASE)
        val questProgress = Regex("""(?:(?:Completed|Progress):\s*)?\d+\s*/\s*\d+|.+\(\d+\s*/\s*\d+\)""", RegexOption.IGNORE_CASE)
        val sectionHeader = Regex("""[\p{L}][\p{L} ]*:""")
        val count = Regex("""(\d+)\s*/\s*(\d+)""")
        val trailingCount = Regex("""\(\d+\s*/\s*\d+\)$""")
        val finished = Regex("""complete|ready|done""", RegexOption.IGNORE_CASE)
    }
}
