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
    private var bloodOpenedAt: Long? = null
    private var moveAtTick: Long? = null

    fun observe(raw: String, nowMs: Long, tick: Long): Int? {
        val line = stripFormatting(raw).trim()
        if (!line.startsWith(WATCHER)) return null
        if (line == MOVE_LINE) {
            val opened = bloodOpenedAt ?: return null
            val delay = moveDelayTicks((nowMs - opened) / 1000)
            moveAtTick = tick + delay
            return delay
        }
        if (bloodOpenedAt == null) bloodOpenedAt = nowMs
        return null
    }

    fun remainingTicks(tick: Long): Long? = moveAtTick?.let { it - tick }?.takeIf { it > 0 }

    fun moved(tick: Long): Boolean {
        val at = moveAtTick ?: return false
        if (tick < at) return false
        moveAtTick = null
        return true
    }

    fun clear() {
        bloodOpenedAt = null
        moveAtTick = null
    }

    companion object {
        private const val WATCHER = "[BOSS] The Watcher: "
        private const val MOVE_LINE = "[BOSS] The Watcher: Let's see how you can handle this."

        fun moveDelayTicks(secondsSinceOpen: Long): Int = when (secondsSinceOpen) {
            in 31L..33L -> 36
            in 28L..30L -> 33
            in 25L..27L -> 30
            in 22L..24L -> 27
            in 1L..21L -> 24
            else -> (secondsSinceOpen + 3).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        }
    }
}
