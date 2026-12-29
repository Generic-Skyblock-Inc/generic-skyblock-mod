package dev.gsm.features.combat

import dev.gsm.util.cleanText

internal object SlayerParsers {
    enum class Phase { GRIND, BOSS, SLAIN }
    enum class Message { STARTED, SLAIN, COCOONED, COMPLETED, ENDED }
    data class Quest(val boss: String, val progress: String?, val phase: Phase)

    private val boss = Regex("""(?:Revenant Horror|Atoned Horror|Tarantula Broodfather|Conjoined Brood|Sven Packmaster|Packmaster Soul|Voidgloom Seraph|Inferno Demonlord|Riftstalker Bloodfiend|Bloodfiend)(?: (?:VI|IV|V|III|II|I))?""")
    private val progress = Regex("""(?:\([\d,.]+[kKmM]?\s*/\s*[\d,.]+[kKmM]?\)\s*Combat (?:XP|Xp)|[\d,.]+[kKmM]?\s*/\s*[\d,.]+[kKmM]?\s*(?:Combat (?:XP|Xp)|Kills?)|(?:Combat (?:XP|Xp)|Kills?):\s*[\d,.]+[kKmM]?\s*/\s*[\d,.]+[kKmM]?)""")

    fun scoreboard(raw: List<String>): Quest? {
        val lines = raw.map(::cleanText)
        val heading = lines.indexOfFirst { it == "Slayer Quest" || it == "Slayer Quest:" }
        val questLines = if (heading >= 0) lines.drop(heading + 1).take(4) else lines
        val name = questLines.firstOrNull(boss::matches) ?: return null
        val phase = when {
            "Boss slain!" in questLines -> Phase.SLAIN
            "Slay the boss!" in questLines -> Phase.BOSS
            else -> Phase.GRIND
        }
        return Quest(name, questLines.firstOrNull(progress::matches), phase)
    }

    fun chat(raw: String): Message? = when (cleanText(raw)) {
        "SLAYER QUEST STARTED!" -> Message.STARTED
        "NICE! SLAYER BOSS SLAIN!" -> Message.SLAIN
        "YOU COCOONED YOUR SLAYER BOSS" -> Message.COCOONED
        "SLAYER QUEST COMPLETE!" -> Message.COMPLETED
        "SLAYER QUEST FAILED!", "SLAYER QUEST CANCELLED!", "Your Slayer Quest has been cancelled!" -> Message.ENDED
        else -> null
    }
}

internal class SlayerTracker {
    private enum class Status { IDLE, STARTED, GRIND, BOSS, SLAIN, COCOONED, ENDED }

    private var status = Status.IDLE
    private var missingSince: Long? = null
    var quest: SlayerParsers.Quest? = null
        private set
    var bossStarted: Long? = null
        private set
    var lastKill: Long? = null
        private set
    var kills = 0
        private set
    var lastQuestTime: Long? = null
        private set
    var cocoonedAt: Long? = null
        private set
    var lastSpawnTime: Long? = null
        private set
    private var questStartedAt: Long? = null

    val questStarted: Boolean get() = status == Status.STARTED
    val bossSlain: Boolean get() = status == Status.SLAIN
    val bossCocooned: Boolean get() = status == Status.COCOONED
    private val bossCompleted: Boolean get() = bossSlain || bossCocooned

    fun scoreboard(next: SlayerParsers.Quest?, now: Long): Boolean {
        if (next == null) {
            if (missingSince == null) missingSince = now
            expireSidebar(now)
            return false
        }
        missingSince = null
        if (status == Status.ENDED && next.phase != SlayerParsers.Phase.GRIND) return false
        if (bossCompleted && quest?.boss == next.boss &&
            quest?.phase != SlayerParsers.Phase.SLAIN && next.phase != SlayerParsers.Phase.SLAIN) return false
        if (status == Status.STARTED && next.phase == SlayerParsers.Phase.SLAIN) return false
        quest = next
        val previous = status
        when (next.phase) {
            SlayerParsers.Phase.GRIND -> {
                status = Status.GRIND
                bossStarted = null
            }
            SlayerParsers.Phase.BOSS -> {
                status = Status.BOSS
                if (bossStarted == null) {
                    bossStarted = now
                    lastSpawnTime = questStartedAt?.let { (now - it).coerceAtLeast(0) }
                }
            }
            SlayerParsers.Phase.SLAIN -> {
                if (previous == Status.IDLE || previous == Status.ENDED) status = Status.SLAIN else recordKill(now)
            }
        }
        return status == Status.BOSS && previous != Status.BOSS
    }

    fun chat(message: SlayerParsers.Message, now: Long) {
        when (message) {
            SlayerParsers.Message.STARTED -> {
                clearQuest()
                status = Status.STARTED
                questStartedAt = now
            }
            SlayerParsers.Message.SLAIN -> recordKillInQuest(now)
            SlayerParsers.Message.COCOONED -> if (status == Status.BOSS) recordKill(now, Status.COCOONED)
            SlayerParsers.Message.COMPLETED -> {
                recordKillInQuest(now)
                endQuest()
            }
            SlayerParsers.Message.ENDED -> endQuest()
        }
    }

    fun expireSidebar(now: Long) {
        val missing = missingSince ?: return
        if (now - missing < 2_000) return
        if (bossCompleted) quest = null
        else if (status == Status.GRIND || status == Status.BOSS) clearQuest()
    }

    private fun recordKillInQuest(now: Long) {
        if (status in setOf(Status.STARTED, Status.GRIND, Status.BOSS)) recordKill(now)
    }

    private fun endQuest() {
        clearQuest()
        status = Status.ENDED
    }

    private fun recordKill(now: Long, result: Status = Status.SLAIN) {
        if (bossCompleted) return
        lastKill = bossStarted?.let { (now - it).coerceAtLeast(0) }
        lastQuestTime = questStartedAt?.let { (now - it).coerceAtLeast(0) }
        questStartedAt = null
        cocoonedAt = if (result == Status.COCOONED) now else null
        kills++
        bossStarted = null
        status = result
    }

    fun clearQuest() {
        missingSince = null
        quest = null
        bossStarted = null
        questStartedAt = null
        lastSpawnTime = null
        cocoonedAt = null
        status = Status.IDLE
    }

    fun reset() {
        clearQuest()
        lastKill = null
        lastQuestTime = null
        kills = 0
    }
}
