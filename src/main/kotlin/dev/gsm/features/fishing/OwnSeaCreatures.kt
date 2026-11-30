package dev.gsm.features.fishing

import net.minecraft.world.phys.Vec3
import java.util.Locale

internal class OwnSeaCreatures {
    data class Sighting(
        val id: Int, val creature: String, val health: Double?, val maxHealth: Double?, val position: Vec3, val visible: Boolean,
    )

    data class Creature(val creature: String, val spawnedAt: Long, val health: Double?, val maxHealth: Double?)

    data class Kill(val creature: String, val millis: Long)

    private data class Catch(val creature: String, val at: Long)

    private class Tracked(val creature: String, val spawnedAt: Long) {
        var health: Double? = null
        var maxHealth: Double? = null
        var position: Vec3 = Vec3.ZERO
        var visible = false
    }

    private val pending = mutableListOf<Catch>()
    private val firstSeen = mutableMapOf<Int, Long>()
    private val tracked = linkedMapOf<Int, Tracked>()

    val visible: List<Creature>
        get() = tracked.values.filter { it.visible }.map { Creature(it.creature, it.spawnedAt, it.health, it.maxHealth) }

    fun caught(creature: String, now: Long) {
        pending += Catch(creature, now)
    }

    fun owns(id: Int): Boolean = id in tracked

    fun awaiting(creature: String): Boolean = pending.any { it.creature == creature }

    fun observe(sightings: List<Sighting>, player: Vec3, now: Long): List<Kill> =
        observe(sightings, player, now) { true }

    fun observe(sightings: List<Sighting>, player: Vec3, now: Long, chunkLoaded: (Vec3) -> Boolean): List<Kill> = buildList {
        pending.removeAll { now - it.at > BIND_WINDOW_MILLIS }
        val present = sightings.associateBy(Sighting::id)
        firstSeen.keys.retainAll(present.keys)
        for (sighting in sightings) firstSeen.putIfAbsent(sighting.id, now)
        for (sighting in sightings) {
            if (sighting.id in tracked || !sighting.visible || sighting.health == 0.0) continue
            val seenAt = firstSeen.getValue(sighting.id)
            val catch = pending.firstOrNull { it.creature == sighting.creature && seenAt >= it.at - SPAWN_LEAD_MILLIS } ?: continue
            pending.remove(catch)
            tracked[sighting.id] = Tracked(catch.creature, catch.at)
        }
        val iterator = tracked.entries.iterator()
        while (iterator.hasNext()) {
            val (id, creature) = iterator.next()
            val sighting = present[id]
            if (sighting == null) {
                iterator.remove()
                val nearby = creature.position.closerThan(player, KILL_RANGE)
                val age = now - creature.spawnedAt
                if (nearby && age in 0 until BarnTimer.lifetime && chunkLoaded(creature.position)) add(Kill(creature.creature, age))
                continue
            }
            creature.position = sighting.position
            creature.visible = sighting.visible
            if (!sighting.visible) continue
            creature.health = sighting.health
            creature.maxHealth = sighting.maxHealth
            if (sighting.health == 0.0) {
                iterator.remove()
                add(Kill(creature.creature, now - creature.spawnedAt))
            }
        }
    }

    fun clear() {
        pending.clear()
        firstSeen.clear()
        tracked.clear()
    }

    companion object {
        private const val BIND_WINDOW_MILLIS = 3_000L
        private const val SPAWN_LEAD_MILLIS = 1_000L
        private const val KILL_RANGE = 32.0

        fun formatKillTime(millis: Long): String {
            val seconds = millis.coerceAtLeast(0) / 1000.0
            if (seconds < 60) return String.format(Locale.ROOT, "%.1fs", seconds)
            val minutes = (seconds / 60).toInt()
            return String.format(Locale.ROOT, "%dm %.1fs", minutes, seconds - minutes * 60)
        }
    }
}

internal class OtherRareCreatures {
    private val firstSeen = mutableMapOf<Int, Long>()
    private val settled = mutableSetOf<Int>()

    fun observe(sightings: List<OwnSeaCreatures.Sighting>, own: OwnSeaCreatures, now: Long): List<String> = buildList {
        val present = sightings.mapTo(HashSet(), OwnSeaCreatures.Sighting::id)
        firstSeen.keys.retainAll(present)
        settled.retainAll(present)
        for (sighting in sightings) {
            if (sighting.id in settled || sighting.health == 0.0 || !FishingParsers.isRareCreature(sighting.creature)) continue
            if (own.owns(sighting.id)) {
                settled += sighting.id
                continue
            }
            val seenAt = firstSeen.getOrPut(sighting.id) { now }
            if (!sighting.visible || now - seenAt < OWN_BIND_GRACE_MILLIS || own.awaiting(sighting.creature)) continue
            settled += sighting.id
            add(sighting.creature)
        }
    }

    fun clear() {
        firstSeen.clear()
        settled.clear()
    }

    private companion object {
        const val OWN_BIND_GRACE_MILLIS = 2_000L
    }
}
