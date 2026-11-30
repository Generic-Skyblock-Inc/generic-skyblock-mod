package dev.gsm.features.dungeons

import dev.gsm.util.stripFormatting

internal enum class CryptTrigger(val label: String) {
    RUN_TIME("Run time"), BOSS_ENTRY("Boss entry");

    companion object {
        fun fromLabel(label: String): CryptTrigger = entries.first { it.label == label }
    }
}

internal class CryptReminder {
    private var reminded = false

    fun shouldRemind(trigger: CryptTrigger, delaySeconds: Int, progress: DungeonProgress): Boolean {
        if (reminded || progress.abandoned || progress.crypts >= MAX_CRYPTS) return false
        val due = when (trigger) {
            CryptTrigger.RUN_TIME -> !progress.bossEntered && progress.elapsedSeconds >= delaySeconds
            CryptTrigger.BOSS_ENTRY -> progress.bossEntered
        }
        if (due) reminded = true
        return due
    }

    fun clear() {
        reminded = false
    }

    companion object {
        const val MAX_CRYPTS = 5

        fun format(template: String, crypts: Int): String = template.replace("{crypts}", crypts.toString())
    }
}

internal enum class DoorKind { WITHER, BLOOD }

internal data class DoorSpot(val x: Int, val z: Int)

internal object DungeonDoorGrid {
    const val FLOOR_Y = 69
    const val HEIGHT = 4
    private const val ROOMS = 6
    private const val ROOM_SIZE = 32
    private const val ORIGIN = -200
    private const val DOOR_CENTER = 15
    private const val GAP_CENTER = 31

    val spots: List<DoorSpot> = buildList {
        for (x in 0 until ROOMS) {
            for (z in 0 until ROOMS) {
                val minX = ORIGIN + x * ROOM_SIZE
                val minZ = ORIGIN + z * ROOM_SIZE
                if (z < ROOMS - 1) add(DoorSpot(minX + DOOR_CENTER, minZ + GAP_CENTER))
                if (x < ROOMS - 1) add(DoorSpot(minX + GAP_CENTER, minZ + DOOR_CENTER))
            }
        }
    }
}

internal class DungeonKeyTracker {
    var witherKey = false
        private set
    var bloodKey = false
        private set
    var bloodOpened = false
        private set

    fun hasKey(kind: DoorKind): Boolean = when (kind) {
        DoorKind.WITHER -> witherKey
        DoorKind.BLOOD -> bloodKey
    }

    fun observe(raw: String) {
        val line = stripFormatting(raw).trim()
        when {
            witherObtained.matches(line) || line == "A Wither Key was picked up!" -> witherKey = true
            bloodObtained.matches(line) || line == "A Blood Key was picked up!" -> bloodKey = true
        }
        when (val message = DungeonBossParser.parse(line)) {
            is DungeonBossMessage.KeyPickedUp -> when (message.key) {
                DungeonKey.WITHER -> witherKey = true
                DungeonKey.BLOOD -> bloodKey = true
            }
            is DungeonBossMessage.DoorOpened -> when (message.key) {
                DungeonKey.WITHER -> witherKey = false
                DungeonKey.BLOOD -> {
                    bloodKey = false
                    bloodOpened = true
                }
            }
            else -> Unit
        }
    }

    fun clear() {
        witherKey = false
        bloodKey = false
        bloodOpened = false
    }

    private companion object {
        val witherObtained = Regex("""(?:\[[^]]+]\s+)?\w{1,16} has obtained Wither Key!?""")
        val bloodObtained = Regex("""(?:\[[^]]+]\s+)?\w{1,16} has obtained Blood Key!?""")
    }
}

internal class WatcherMoveTimer {
    private var bloodOpenedTick: Long? = null
    private var moveAtTick: Long? = null

    val bloodOpened: Boolean get() = bloodOpenedTick != null

    fun observe(raw: String, tick: Long): Int? {
        val line = stripFormatting(raw).trim()
        if (line in OPEN_LINES) {
            bloodOpenedTick = tick
            moveAtTick = null
            return null
        }
        if (line != MOVE_LINE) return null
        val opened = bloodOpenedTick ?: return null
        val moveAt = opened + (predictedMoveTicks(tick - opened) ?: return null)
        moveAtTick = moveAt
        return (moveAt - tick).toInt()
    }

    fun remainingTicks(tick: Long): Long? = moveAtTick?.let { it - tick }?.takeIf { it > 0 }

    fun moved(tick: Long): Boolean {
        val at = moveAtTick ?: return false
        if (tick < at) return false
        moveAtTick = null
        return true
    }

    fun clear() {
        bloodOpenedTick = null
        moveAtTick = null
    }

    companion object {
        private const val TICKS_PER_SECOND = 20
        private const val CHAT_DELAY_TICKS = 2
        private const val MOVE_LINE = "[BOSS] The Watcher: Let's see how you can handle this."
        private val OPEN_LINES = setOf(
            "[BOSS] The Watcher: Things feel a little more roomy now, eh?",
            "[BOSS] The Watcher: Oh.. hello?",
            "[BOSS] The Watcher: I'm starting to get tired of seeing you around here...",
            "[BOSS] The Watcher: You've managed to scratch and claw your way here, eh?",
            "[BOSS] The Watcher: So you made it this far... interesting.",
            "[BOSS] The Watcher: Ah, we meet again...",
            "[BOSS] The Watcher: Ah, you've finally arrived.",
        )

        fun predictedMoveTicks(ticksFromOpenToMoveLine: Long): Long? {
            val seconds = (ticksFromOpenToMoveLine + CHAT_DELAY_TICKS).toDouble() / TICKS_PER_SECOND
            val moveSeconds = when {
                seconds < 1.0 -> return null
                seconds < 22.0 -> 24
                seconds < 25.0 -> 27
                seconds < 28.0 -> 30
                seconds < 31.0 -> 33
                seconds <= 34.0 -> 36
                else -> return null
            }
            return moveSeconds.toLong() * TICKS_PER_SECOND
        }
    }
}

internal object TankRange {
    const val RADIUS = 30.0

    data class Member(val name: String, val tank: Boolean, val x: Double, val y: Double, val z: Double)

    data class Coverage(val tank: String, val inside: List<String>, val outside: List<String>)

    fun coverage(members: List<Member>): List<Coverage> = members.filter(Member::tank).map { tank ->
        val (inside, outside) = members.filter { it.name != tank.name }.partition { inRange(tank, it) }
        Coverage(tank.name, inside.map(Member::name), outside.map(Member::name))
    }

    fun protectedNames(members: List<Member>): Set<String> =
        members.filter { member -> members.any { it.tank && it.name != member.name && inRange(it, member) } }
            .mapTo(mutableSetOf(), Member::name)

    private fun inRange(tank: Member, other: Member): Boolean {
        val dx = tank.x - other.x
        val dy = tank.y - other.y
        val dz = tank.z - other.z
        return dx * dx + dy * dy + dz * dz <= RADIUS * RADIUS
    }
}

internal class StartConfirmation(private val windowMs: Long) {
    private var armedAt: Long? = null

    fun allowsStart(partySize: Int?, now: Long): Boolean {
        if (partySize == null || partySize >= FULL_PARTY) return true
        val armed = armedAt
        if (armed != null && now - armed in 0..windowMs) {
            armedAt = null
            return true
        }
        armedAt = now
        return false
    }

    fun clear() {
        armedAt = null
    }

    companion object {
        const val FULL_PARTY = 5
        const val MENU_TITLE = "Ready Up"
        private val partyHeader = Regex("""^Party \(([1-5])\)$""")

        fun partySize(tabLines: List<String>): Int? = tabLines.firstNotNullOfOrNull { line ->
            partyHeader.matchEntire(stripFormatting(line).trim())?.groupValues?.get(1)?.toInt()
        }
    }
}
