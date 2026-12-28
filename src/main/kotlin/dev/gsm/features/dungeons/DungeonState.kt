package dev.gsm.features.dungeons

import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.EventBus
import dev.gsm.core.event.GsmEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.SkyBlockTextUpdateEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockState
import dev.gsm.features.settings.ClassColors
import dev.gsm.util.cleanText
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.util.ARGB
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityEvent
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.phys.Vec3

internal enum class DungeonClass(val defaultColor: Int) {
    ARCHER(0xDCA656), BERSERK(0xDC7775), MAGE(0x78AFE6), HEALER(0xD88BBC), TANK(0x80C985);

    val color: Int get() = ClassColors.colorOf(this)
}

internal enum class DungeonBonus(val label: String) {
    MIMIC("Mimic killed"), PRINCE("Prince killed"), BAT("Bat killed"),
}

internal data class DungeonBonusEvent(val bonus: DungeonBonus, val reportedByParty: Boolean, val seenAt: Vec3? = null) : GsmEvent

internal object DungeonState {
    var run = 0
        private set
    var progress: DungeonProgress? = null
        private set
    var secretsFound: Int? = null
        private set
    var secretsKnown = false
        private set
    val splits = DungeonSplits()
    var teammates = emptyMap<String, DungeonClass>()
        private set

    fun classColor(player: String, fallback: Int): Int = teammates[player.lowercase()]?.let { ARGB.opaque(it.color) } ?: fallback

    var scoreboardSeconds = 0
        private set

    private var finished = false
    val runFinished: Boolean get() = finished
    private var knownPuzzles = 0
    private var startedAt: Long? = null
    private var endedAt: Long? = null
    private var bus: EventBus? = null

    private val startCountdown = Regex("""(?:Dungeon starts in|Starting in) ([1-4]) seconds?\.""")
    private val cleared = Regex("""Cleared: (\d+(?:\.\d+)?)%(?: \(\d+\))?(?: [A-S]\+?)?""")
    private val elapsed = Regex("""(?:Time|Time Elapsed):\s*(?:(\d+)h\s*)?(?:(\d+)m\s*)?(\d+)s""")
    private val defeatedIn = Regex("""☠ Defeated .+ in (?:(\d+)h\s*)?(?:(\d+)m\s*)?(\d+)s(?:\s*\(NEW RECORD!\))?""")
    private val teamRow = Regex(
        """^(?:\[[^]]+]\s+)*([A-Za-z0-9_]{1,16})\s+.*?\((Archer|Berserk(?:er)?|Mage|Healer|Tank|Dead)(?:\s+[IVXLCDM0-9]+)?\)""",
        RegexOption.IGNORE_CASE,
    )
    private val puzzleCount = Regex("""Puzzles: \((\d+)\)""")
    private val puzzle = Regex("""[^:]+: \[([✔✓✖✘X✦])](?: \([^)]+\))?""")
    private val party = Regex("""Party > [^:]+?:\s*(.+)""")
    private val mimicMessage = Regex("""Mimic (?:killed|slain|dead)[!.]?|\${'$'}SKYTILS-DUNGEON-SCORE-MIMIC\${'$'}""", RegexOption.IGNORE_CASE)
    private val princeMessage = Regex("""Prince (?:killed|slain|dead)[!.]?""", RegexOption.IGNORE_CASE)
    private val batMessage = Regex("""Bat (?:killed|slain|dead)[!.]?""", RegexOption.IGNORE_CASE)

    fun register(events: EventBus, skyBlock: SkyBlockState) {
        bus = events
        val catacombs = setOf(SkyBlockIsland.CATACOMBS)
        events.subscribe<SkyBlockTextUpdateEvent> { onTextUpdate(skyBlock, it) }
        events.subscribe<ChatMessageEvent>(islandScope = catacombs) {
            if (!it.actionbar) onChat(events, cleanText(it.plain))
        }
        events.subscribe<WorldChangeEvent> { reset() }
        events.subscribe<ServerDisconnectEvent> { reset() }
        events.subscribe<ClientTickEvent>(islandScope = catacombs) {
            val state = progress ?: return@subscribe
            if (finished) return@subscribe
            val time = runSeconds()
            if (time > state.elapsedSeconds) progress = state.copy(elapsedSeconds = time)
        }
    }

    fun score(paul: Boolean, spiritPet: Boolean): DungeonScore? =
        progress?.let { DungeonScoreCalculator.calculate(it, paul, spiritPet) }

    private fun reset(floor: DungeonFloor? = null) {
        run++
        progress = floor?.let(::DungeonProgress)
        secretsFound = null
        secretsKnown = false
        splits.clear()
        knownPuzzles = 0
        teammates = emptyMap()
        finished = false
        startedAt = null
        endedAt = null
        scoreboardSeconds = 0
    }

    private fun onTextUpdate(skyBlock: SkyBlockState, event: SkyBlockTextUpdateEvent) {
        val floor = skyBlock.dungeonFloor
            ?.takeIf { skyBlock.inSkyBlock && skyBlock.island == SkyBlockIsland.CATACOMBS }
            ?.let { name -> DungeonFloor.entries.firstOrNull { it.name == name } }
        if (floor == null) {
            if (progress != null) reset()
            return
        }
        val newFloor = progress?.floor != floor
        if (newFloor) reset(floor)
        if (newFloor || event.sidebarChanged) onText(skyBlock.scoreboardLines)
        if (newFloor || event.tabChanged) onTab(skyBlock.tabLines)
    }

    private fun onTab(lines: List<String>) {
        val rows = lines.map(::cleanText)
        onText(rows)
        teammates = rows.mapNotNull { line ->
            val match = teamRow.find(line) ?: return@mapNotNull null
            val (name, role) = match.destructured
            val player = name.lowercase()
            val dungeonClass = if (role.equals("dead", ignoreCase = true)) {
                teammates[player] ?: return@mapNotNull null
            } else {
                DungeonClass.valueOf(role.uppercase().replace("BERSERKER", "BERSERK"))
            }
            player to dungeonClass
        }.toMap()
    }

    private fun onText(lines: List<String>) {
        val rows = lines.map(::cleanText)
        var state = progress ?: return
        for (line in rows) {
            val time = readElapsed(elapsed, line)
            if (time != null && !finished) {
                if (time > 0 && startedAt == null) startedAt = nowMs() - time * 1000L
                scoreboardSeconds = maxOf(scoreboardSeconds, time)
                state = state.copy(elapsedSeconds = maxOf(state.elapsedSeconds, time))
            }
            cleared.matchEntire(line)?.let { match ->
                state = state.copy(clearedPercent = match.groupValues[1].toDouble())
            }
            if (line.startsWith("Secrets Found: ")) {
                val number = line.removePrefix("Secrets Found: ")
                if (number.endsWith('%')) {
                    number.dropLast(1).toDoubleOrNull()?.let {
                        secretsKnown = true
                        state = state.copy(secretsPercent = it)
                    }
                } else number.toIntOrNull()?.let { secretsFound = it }
            }
            readCount(line, "Crypts: ")?.let { state = state.copy(crypts = it) }
            readCount(line, "Team Deaths: ")?.let { state = state.copy(deaths = it) }
        }
        progress = readTabProgress(state, rows, knownPuzzles).copy(completedPercent = state.clearedPercent)
        knownPuzzles = maxOf(knownPuzzles, rows.count(puzzle::matches))
    }

    internal fun readTabProgress(state: DungeonProgress, rows: List<String>, lastPuzzleCount: Int = 0): DungeonProgress {
        val completed = rows.firstNotNullOfOrNull { readCount(it, "Completed Rooms: ") } ?: state.completedRooms
        val expected = rows.firstNotNullOfOrNull { puzzleCount.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
        val states = rows.mapNotNull { puzzle.matchEntire(it)?.groupValues?.get(1)?.single() }
        if (expected == null && (states.isEmpty() || states.size < lastPuzzleCount) ||
            expected != null && states.size != expected
        ) return state.copy(completedRooms = completed)
        return state.copy(
            completedRooms = completed,
            failedPuzzles = states.count { it == '✖' || it == '✘' || it == 'X' },
            pendingPuzzles = states.count { it == '✦' },
        )
    }

    private fun onChat(events: EventBus, line: String) {
        val state = progress ?: return
        val countdown = startCountdown.matchEntire(line)?.groupValues?.get(1)?.toInt()
        if (countdown != null) {
            val now = nowMs()
            if (!finished && startedAt?.let { now < it } == true) return
            val partyAtStart = teammates
            reset(state.floor)
            teammates = partyAtStart
            startedAt = now + countdown * 1000L
            return
        }
        if (!finished) {
            splits.observe(state.floor, line, maxOf(state.elapsedSeconds, runSeconds()))
            val bloodCleared = splits[DungeonSplit.BLOOD_CLEARED] != null
            val bossEntered = splits[DungeonSplit.BOSS_ENTRY] != null
            if (bloodCleared != state.bloodCleared || bossEntered != state.bossEntered) {
                progress = state.copy(bloodCleared = bloodCleared, bossEntered = bossEntered)
            }
        }
        if (DungeonBossParser.isDefeat(line)) {
            progress = (progress ?: state).copy(abandoned = true)
            finish()
            return
        }
        if (DungeonBossParser.completesRun(line)) {
            readElapsed(defeatedIn, line)?.let {
                progress = (progress ?: state).copy(elapsedSeconds = it)
                scoreboardSeconds = it
            }
            finish()
        }
        if (line == "A Prince falls. +1 Bonus Score") markBonus(events, DungeonBonus.PRINCE)
        if (line == "A Bat has been slain. +1 Bonus Score") markBonus(events, DungeonBonus.BAT)
        val message = party.matchEntire(line)?.groupValues?.get(1)
        if (message != null) {
            if (mimicMessage.matches(message)) markBonus(events, DungeonBonus.MIMIC, reportedByParty = true)
            if (princeMessage.matches(message)) markBonus(events, DungeonBonus.PRINCE, reportedByParty = true)
            if (batMessage.matches(message)) markBonus(events, DungeonBonus.BAT, reportedByParty = true)
        }
    }

    @JvmStatic
    fun onEntityEvent(entity: Entity, eventId: Byte) {
        if (eventId != EntityEvent.DEATH || entity !is Zombie || !entity.isBaby) return
        val seen = Minecraft.getInstance().player?.hasLineOfSight(entity) == true
        onBabyZombieDeath(entity.position().takeIf { seen })
    }

    internal fun onBabyZombieDeath(position: Vec3? = null) {
        val events = bus ?: return
        val state = progress ?: return
        if (finished || state.bossEntered) return
        markBonus(events, DungeonBonus.MIMIC, seenAt = position)
    }

    private fun markBonus(events: EventBus, bonus: DungeonBonus, reportedByParty: Boolean = false, seenAt: Vec3? = null) {
        val state = progress ?: return
        progress = when (bonus) {
            DungeonBonus.MIMIC -> {
                if (!state.floor.hasMimic || state.mimicKilled) return
                state.copy(mimicKilled = true)
            }
            DungeonBonus.PRINCE -> {
                if (state.princeKilled) return
                state.copy(princeKilled = true)
            }
            DungeonBonus.BAT -> {
                if (state.batKilled) return
                state.copy(batKilled = true)
            }
        }
        events.post(DungeonBonusEvent(bonus, reportedByParty, seenAt))
    }

    fun realElapsedMs(): Long? = startedAt?.let { ((endedAt ?: nowMs()) - it).coerceAtLeast(0) }

    private fun finish() {
        if (!finished) endedAt = nowMs()
        finished = true
    }

    private fun runSeconds(): Int =
        startedAt?.let { ((nowMs() - it).coerceAtLeast(0) / 1000).toInt() } ?: 0

    private fun readCount(line: String, prefix: String): Int? =
        if (line.startsWith(prefix)) line.removePrefix(prefix).toIntOrNull() else null

    private fun readElapsed(pattern: Regex, line: String): Int? {
        val match = pattern.matchEntire(line) ?: return null
        val (hours, minutes, seconds) = match.destructured
        return (hours.toIntOrNull() ?: 0) * 3600 + (minutes.toIntOrNull() ?: 0) * 60 + (seconds.toIntOrNull() ?: 0)
    }
}
