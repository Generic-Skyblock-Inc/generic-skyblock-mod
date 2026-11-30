package dev.gsm.features.fishing

import net.minecraft.world.phys.Vec3

internal class LootshareCircles {
    data class Sighting(val id: Int, val position: Vec3, val visible: Boolean)

    data class Circle(val center: Vec3, val inRange: Boolean)

    private val lastVisible = mutableMapOf<Int, Long>()

    fun observe(rareSightings: List<Sighting>, player: Vec3, now: Long): List<Circle> {
        lastVisible.keys.retainAll(rareSightings.mapTo(HashSet(), Sighting::id))
        for (sighting in rareSightings) if (sighting.visible) lastVisible[sighting.id] = now
        val circles = mutableListOf<Circle>()
        for (sighting in rareSightings) {
            val seenAt = lastVisible[sighting.id] ?: continue
            if (now - seenAt > VISIBLE_GRACE_MILLIS) continue
            val crowded = circles.count { it.center.closerThan(sighting.position, MERGE_DISTANCE) } >= MAX_OVERLAPPING
            if (crowded) continue
            circles += Circle(sighting.position, sighting.position.closerThan(player, RANGE))
        }
        return circles
    }

    fun clear() = lastVisible.clear()

    companion object {
        const val RANGE = 30.0
        private const val VISIBLE_GRACE_MILLIS = 1_000L
        private const val MERGE_DISTANCE = 10.0
        private const val MAX_OVERLAPPING = 2
    }
}
