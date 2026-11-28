package dev.gsm.features.dungeons

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.stripFormatting

internal enum class DungeonBossPhase(val label: String) {
    MAXOR("Maxor"), STORM("Storm"), GOLDOR("Goldor"), NECRON("Necron"), WITHER_KING("Wither King"),
}

internal enum class DungeonKey(val label: String) {
    BLOOD("Blood"), WITHER("Wither"),
}

internal enum class DungeonBlessing(val label: String) {
    POWER("Power"), WISDOM("Wisdom"), LIFE("Life"), STONE("Stone"), TIME("Time"),
}

internal data class BlessingLevel(val roman: String, val value: Int)

internal sealed interface DungeonBossMessage {
    data object BloodFull : DungeonBossMessage
    data object BloodReady : DungeonBossMessage
    data object RunStarting : DungeonBossMessage
    data class KeyPickedUp(val key: DungeonKey) : DungeonBossMessage
    data class DoorOpened(val key: DungeonKey, val player: String? = null) : DungeonBossMessage
    data class PhaseStarted(val phase: DungeonBossPhase) : DungeonBossMessage
    data class Terminal(val player: String, val completed: Int, val total: Int) : DungeonBossMessage
    data object GateDestroyed : DungeonBossMessage
    data object CoreOpening : DungeonBossMessage
    data class Leap(val player: String) : DungeonBossMessage
    data object RunCompleted : DungeonBossMessage
}

internal object DungeonBossParser {
    private val keyPickup = Regex("""RIGHT CLICK on (the BLOOD DOOR|a WITHER door) to open it\. This key can only be used to open 1 door!""")
    private val doorOpened = Regex("""(?:\[[^]\r\n]+]\s+)?(\w+) opened a (WITHER|Blood) door!""")
    private val terminal = Regex("""(\w+) (?:activated|completed) a (?:terminal|lever|device)! \((\d)/([78])\)""")
    private val leap = Regex("""You have teleported to (\w+)!""")
    private val runCompleted = Regex("""Time Elapsed: (?:\d+h\s*)?(?:\d+m\s*)?\d+s""")
    private val blessing = Regex("""\bBlessing of (Power|Life|Wisdom|Stone|Time) ([IVX]+)\b""")
    private val blessingsByName = DungeonBlessing.entries.associateBy(DungeonBlessing::label)

    fun parse(raw: String): DungeonBossMessage? {
        val line = stripFormatting(raw).trim()
        when (line) {
            "Dungeon starts in 1 second." -> return DungeonBossMessage.RunStarting
            "[BOSS] The Watcher: That will be enough for now." -> return DungeonBossMessage.BloodFull
            "[BOSS] The Watcher: You have proven yourself. You may pass." -> return DungeonBossMessage.BloodReady
            "[BOSS] Maxor: WELL! WELL! WELL! LOOK WHO'S HERE!" -> return DungeonBossMessage.PhaseStarted(DungeonBossPhase.MAXOR)
            "[BOSS] Storm: Pathetic Maxor, just like expected." -> return DungeonBossMessage.PhaseStarted(DungeonBossPhase.STORM)
            "[BOSS] Goldor: Who dares trespass into my domain?" -> return DungeonBossMessage.PhaseStarted(DungeonBossPhase.GOLDOR)
            "[BOSS] Necron: You went further than any human before, congratulations." -> return DungeonBossMessage.PhaseStarted(DungeonBossPhase.NECRON)
            "[BOSS] Necron: All this, for nothing...",
            "[BOSS] Wither King: I no longer wish to fight, but I know that will not stop you.",
            "[BOSS] Wither King: You... again?" -> return DungeonBossMessage.PhaseStarted(DungeonBossPhase.WITHER_KING)
            "The gate has been destroyed!" -> return DungeonBossMessage.GateDestroyed
            "The Core entrance is opening!" -> return DungeonBossMessage.CoreOpening
        }
        keyPickup.matchEntire(line)?.let {
            val key = if (it.groupValues[1] == "the BLOOD DOOR") DungeonKey.BLOOD else DungeonKey.WITHER
            return DungeonBossMessage.KeyPickedUp(key)
        }
        parseDoor(line)?.let { return it }
        terminal.matchEntire(line)?.let {
            val (player, count, size) = it.destructured
            val completed = count.toInt()
            val total = size.toInt()
            return DungeonBossMessage.Terminal(player, completed, total).takeIf { completed in 1..total }
        }
        leap.matchEntire(line)?.let { return DungeonBossMessage.Leap(it.groupValues[1]) }
        return DungeonBossMessage.RunCompleted.takeIf { runCompleted.matches(line) }
    }

    private fun parseDoor(line: String): DungeonBossMessage.DoorOpened? {
        if (line == "The BLOOD DOOR has been opened!") return DungeonBossMessage.DoorOpened(DungeonKey.BLOOD)
        val (player, door) = doorOpened.matchEntire(line)?.destructured ?: return null
        val key = if (door == "WITHER") DungeonKey.WITHER else DungeonKey.BLOOD
        return DungeonBossMessage.DoorOpened(key, player)
    }

    fun parseBlessings(lines: List<String>): Map<DungeonBlessing, BlessingLevel> = buildMap {
        for (line in lines) {
            for (match in blessing.findAll(stripFormatting(line))) {
                val (name, roman) = match.destructured
                val kind = blessingsByName.getValue(name)
                val value = SkyBlockNumbers.parseRomanNumeral(roman)?.takeIf { it in 1..39 } ?: continue
                if (kind == DungeonBlessing.TIME && value != 5) continue
                put(kind, BlessingLevel(SkyBlockNumbers.toRomanNumeral(value), value))
            }
        }
    }
}

internal class DungeonBossTracker {
    data class PhaseSplit(val phase: DungeonBossPhase, val durationMs: Long)
    data class PhaseTransition(val previousSplit: PhaseSplit?)

    var phase: DungeonBossPhase? = null
        private set
    var goldor: GoldorProgress? = null
        private set

    private var startedAt = 0L
    private var finished = false
    private val splits = mutableMapOf<DungeonBossPhase, PhaseSplit>()
    private var run: Int? = null

    fun split(phase: DungeonBossPhase): PhaseSplit? = splits[phase]

    fun syncRun(currentRun: Int) {
        if (run == currentRun) return
        clear()
        run = currentRun
    }

    fun enter(next: DungeonBossPhase, now: Long): PhaseTransition? {
        if (finished) return null
        val previous = phase
        if (previous != null && next <= previous) return null
        val split = previous?.takeIf { next.ordinal == it.ordinal + 1 }?.let { recordSplit(it, now) }
        phase = next
        startedAt = now
        goldor = if (next == DungeonBossPhase.GOLDOR) GoldorProgress() else null
        return PhaseTransition(split)
    }

    fun finish(expected: DungeonBossPhase, now: Long): PhaseSplit? {
        if (finished || phase != expected) return null
        finished = true
        phase = null
        goldor = null
        return recordSplit(expected, now)
    }

    fun clear() {
        phase = null
        goldor = null
        startedAt = 0
        finished = false
        run = null
        splits.clear()
    }

    private fun recordSplit(phase: DungeonBossPhase, now: Long): PhaseSplit =
        PhaseSplit(phase, (now - startedAt).coerceAtLeast(0)).also { splits[phase] = it }
}

internal class GoldorProgress {
    var stage = 1
        private set
    var completed = 0
        private set
    var coreOpening = false
        private set

    val stages: Int get() = stageTotals.size
    val total: Int get() = stageTotals[stage - 1]
    private var lastTerminal: DungeonBossMessage.Terminal? = null

    fun observe(terminal: DungeonBossMessage.Terminal) {
        if (coreOpening || terminal == lastTerminal || terminal.total != total || terminal.completed !in (completed + 1)..total) return
        lastTerminal = terminal
        completed = terminal.completed
        if (completed == total && stage < stages) {
            stage++
            completed = 0
        }
    }

    fun openCore(): Boolean {
        if (coreOpening) return false
        coreOpening = true
        stage = stages
        completed = total
        return true
    }

    private companion object {
        val stageTotals = listOf(7, 8, 7, 7)
    }
}
