package dev.gsm.features.mining

import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.util.stripFormatting
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

internal object PowderChestsLogic {
    fun isChestUncovered(raw: String): Boolean = stripFormatting(raw).trim() == "You uncovered a treasure chest!"

    class Tracker {
        private val chests = linkedSetOf<Position>()
        private var pending = 0
        private var searchTicksLeft = 0

        val active: Set<Position> get() = chests

        val searching: Boolean get() = pending > 0

        fun uncovered() {
            pending++
            searchTicksLeft = SEARCH_TICKS
        }

        fun tick() {
            if (pending > 0 && --searchTicksLeft <= 0) pending = 0
        }

        fun claim(nearbyChests: Collection<Position>, player: Position): Boolean {
            if (pending == 0) return false
            val chest = nearbyChests.asSequence().filter { it !in chests && distanceSquared(it, player) <= MAX_DISTANCE_SQUARED }
                .minByOrNull { distanceSquared(it, player) } ?: return false
            chests.add(chest)
            pending--
            return true
        }

        fun prune(isChest: (Position) -> Boolean): Boolean = chests.removeAll { !isChest(it) }

        fun clear() {
            chests.clear()
            pending = 0
            searchTicksLeft = 0
        }
    }

    enum class LockSound { PICKED, FAILED, OPENED }

    fun lockSound(id: String, pitch: Float): LockSound? = when (id) {
        LOCK_PICKED_SOUND -> LockSound.PICKED.takeIf { abs(pitch - 1f) < PITCH_TOLERANCE }
        LOCK_FAILED_SOUND -> LockSound.FAILED
        CHEST_OPENED_SOUND -> LockSound.OPENED
        else -> null
    }

    class LockPicks {
        private class Spark(val position: Vec3, val atMs: Long)

        private val sparks = ArrayDeque<Spark>()
        private var picked = 0
        private var needed = 0

        fun spark(position: Vec3, nowMs: Long) {
            prune(nowMs)
            sparks.addLast(Spark(position, nowMs))
        }

        fun heard(sound: LockSound, lookingAtChest: Boolean) {
            when (sound) {
                LockSound.PICKED -> if (lookingAtChest) {
                    picked++
                    sparks.clear()
                }
                LockSound.FAILED -> restart()
                LockSound.OPENED -> {
                    needed = minOf(picked, MAX_LOCKS)
                    restart()
                }
            }
        }

        fun restart() {
            picked = 0
            sparks.clear()
        }

        fun nextSpot(chestCenter: Vec3, nowMs: Long): Vec3? {
            prune(nowMs)
            val near = sparks.filter { it.position.closerThan(chestCenter, SPARK_RANGE) }
            if (near.isEmpty()) return null
            val sum = near.fold(Vec3.ZERO) { total, spark -> total.add(spark.position) }
            return sum.scale(1.0 / near.size)
        }

        fun progress(): String? = if (needed > 0) "${minOf(picked, needed)}/$needed" else null

        fun clear() {
            restart()
            needed = 0
        }

        private fun prune(nowMs: Long) {
            while (sparks.isNotEmpty() && nowMs - sparks.first().atMs > SPARK_LIFETIME_MS) sparks.removeFirst()
        }
    }

    private fun distanceSquared(a: Position, b: Position): Int {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return dx * dx + dy * dy + dz * dz
    }

    const val SEARCH_RADIUS = 10
    private const val MAX_DISTANCE_SQUARED = SEARCH_RADIUS * SEARCH_RADIUS
    private const val SEARCH_TICKS = 40
    private const val MAX_LOCKS = 5
    private const val SPARK_LIFETIME_MS = 250L
    private const val SPARK_RANGE = 0.8
    private const val PITCH_TOLERANCE = 1e-3f
    private const val LOCK_PICKED_SOUND = "minecraft:entity.experience_orb.pickup"
    private const val LOCK_FAILED_SOUND = "minecraft:entity.villager.no"
    private const val CHEST_OPENED_SOUND = "minecraft:block.chest.open"
}
