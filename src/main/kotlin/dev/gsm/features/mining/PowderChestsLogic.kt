package dev.gsm.features.mining

import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.util.stripFormatting
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

internal object PowderChestsLogic {
    fun isChestUncovered(raw: String): Boolean = stripFormatting(raw).trim() == "You uncovered a treasure chest!"

    fun isChestPicked(raw: String): Boolean = raw.lineSequence().map { stripFormatting(it).trim() }.any {
        it == "CHEST LOCKPICKED" || it == "You have successfully picked the lock on this chest!"
    }

    class Tracker {
        private val chests = linkedMapOf<Position, Long>()
        private val appeared = linkedMapOf<Position, Long>()
        private val pending = ArrayDeque<Long>()
        private var searchTicksLeft = 0

        val active: Set<Position> get() = chests.keys

        val searching: Boolean get() = pending.isNotEmpty()

        fun uncovered(now: Long) {
            pending.addLast(now)
            searchTicksLeft = SEARCH_TICKS
        }

        fun appeared(chest: Position, now: Long) {
            appeared.values.removeIf { now - it > APPEAR_WINDOW_MS }
            appeared[chest] = now
        }

        fun tick() {
            if (pending.isNotEmpty() && --searchTicksLeft <= 0) pending.clear()
        }

        fun claim(player: Position): Boolean {
            val uncoveredAt = pending.firstOrNull() ?: return false
            val chest = appeared.filter { (chest, at) ->
                chest !in chests && uncoveredAt - at <= APPEAR_WINDOW_MS && distanceSquared(chest, player) <= MAX_DISTANCE_SQUARED
            }.keys.minByOrNull { distanceSquared(it, player) } ?: return false
            appeared.remove(chest)
            chests[chest] = pending.removeFirst()
            return true
        }

        fun timeLeft(chest: Position, now: Long): Long? =
            chests[chest]?.let { CHEST_LIFETIME_MS - (now - it) }?.takeIf { it > 0 }

        fun remove(chest: Position): Boolean = chests.remove(chest) != null

        fun removeNearest(pos: Position): Boolean {
            val nearest = chests.keys.minByOrNull { distanceSquared(it, pos) } ?: return false
            if (distanceSquared(nearest, pos) > MAX_DISTANCE_SQUARED) return false
            chests.remove(nearest)
            return true
        }

        fun prune(isChest: (Position) -> Boolean): Boolean = chests.keys.removeAll { !isChest(it) }

        fun clear() {
            chests.clear()
            appeared.clear()
            pending.clear()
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

        fun isActive(nowMs: Long): Boolean {
            prune(nowMs)
            return picked > 0 || sparks.isNotEmpty()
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

    private const val SEARCH_RADIUS = 10
    private const val MAX_DISTANCE_SQUARED = SEARCH_RADIUS * SEARCH_RADIUS
    private const val SEARCH_TICKS = 40
    private const val APPEAR_WINDOW_MS = 2_000L
    private const val CHEST_LIFETIME_MS = 60_000L
    private const val MAX_LOCKS = 5
    private const val SPARK_LIFETIME_MS = 250L
    private const val SPARK_RANGE = 0.8
    private const val PITCH_TOLERANCE = 1e-3f
    private const val LOCK_PICKED_SOUND = "minecraft:entity.experience_orb.pickup"
    private const val LOCK_FAILED_SOUND = "minecraft:entity.villager.no"
    private const val CHEST_OPENED_SOUND = "minecraft:block.chest.open"
}
