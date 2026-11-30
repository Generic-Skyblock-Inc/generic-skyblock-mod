package dev.gsm.features.fishing

import net.minecraft.world.phys.Vec3

internal class FishedItemWatch {
    data class Sighting(val id: Int, val position: Vec3)

    private var hookAt: Vec3? = null
    private var reeledAt: Long? = null
    private val firstSeen = mutableMapOf<Int, Long>()
    private val fished = mutableMapOf<Int, Long>()

    fun hook(position: Vec3?, now: Long) {
        if (position != null) {
            hookAt = position
            reeledAt = null
        } else if (hookAt != null && reeledAt == null) {
            reeledAt = now
        }
    }

    fun observe(sightings: List<Sighting>, now: Long): Set<Int> {
        val present = sightings.mapTo(HashSet(), Sighting::id)
        firstSeen.keys.retainAll(present)
        fished.keys.retainAll(present)
        fished.values.removeAll { now - it > LABEL_MILLIS }
        val hook = hookAt
        val reeled = reeledAt
        for (sighting in sightings) {
            if (sighting.id in firstSeen) continue
            firstSeen[sighting.id] = now
            val nearHook = hook != null && sighting.position.closerThan(hook, HOOK_RANGE)
            val justReeled = reeled == null || now - reeled <= REEL_WINDOW_MILLIS
            if (nearHook && justReeled) fished[sighting.id] = now
        }
        return fished.keys.toSet()
    }

    fun clear() {
        hookAt = null
        reeledAt = null
        firstSeen.clear()
        fished.clear()
    }

    companion object {
        private const val HOOK_RANGE = 4.0
        private const val REEL_WINDOW_MILLIS = 1_500L
        private const val LABEL_MILLIS = 5_000L

        fun label(name: String, count: Int, coins: Boolean, bait: Boolean): String = when {
            coins -> "+ coins"
            bait -> "- $name"
            count > 1 -> "+ x$count $name"
            else -> "+ $name"
        }

        fun isBait(name: String, count: Int): Boolean = count == 1 && name.endsWith(" Bait")
    }
}
