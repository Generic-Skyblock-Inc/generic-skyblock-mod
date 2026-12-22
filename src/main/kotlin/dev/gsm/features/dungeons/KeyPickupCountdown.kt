package dev.gsm.features.dungeons

import net.minecraft.world.phys.Vec3
import java.util.UUID

internal class KeyPickupCountdown {
    private class Step(val position: Vec3, val at: Long)

    private val trail = ArrayDeque<Step>()
    private val spawnedAt = mutableMapOf<UUID, Long?>()

    fun moved(position: Vec3, now: Long) {
        trail.addLast(Step(position, now))
        while (trail.size > 1 && now - trail[1].at >= WATCHED_MS) trail.removeFirst()
    }

    fun seen(key: UUID, position: Vec3, now: Long) {
        if (key !in spawnedAt) spawnedAt[key] = now.takeIf { wasWatching(position, now) }
    }

    fun secondsLeft(key: UUID, now: Long): Int? {
        val left = PICKUP_MS - (now - (spawnedAt[key] ?: return null))
        return if (left > 0) ((left + 999) / 1000).toInt() else null
    }

    fun clear() {
        trail.clear()
        spawnedAt.clear()
    }

    private fun wasWatching(position: Vec3, now: Long): Boolean {
        val oldest = trail.firstOrNull() ?: return false
        return now - oldest.at >= WATCHED_MS && trail.all { it.position.distanceToSqr(position) <= WATCH_RANGE * WATCH_RANGE }
    }

    private companion object {
        const val PICKUP_MS = 10_000L
        const val WATCHED_MS = 1_000L
        const val WATCH_RANGE = 24.0
    }
}
