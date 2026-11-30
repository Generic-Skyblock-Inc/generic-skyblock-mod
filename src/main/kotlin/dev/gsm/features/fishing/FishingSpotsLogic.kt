package dev.gsm.features.fishing

import dev.gsm.util.stripFormatting
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

internal object FishingSpotsLogic {
    const val GONE_RANGE = 30.0

    private const val HOTSPOT_NAME = "HOTSPOT"
    private const val PERK_MAX_DROP = 1.0
    private const val WORMHOLE_PARTICLE_COUNT = 5
    private const val WORMHOLE_PARTICLE_SPEED = 0.25f

    private val buff = Regex("""([+-]?[\d.,]+%?)\s*[^A-Za-z]*\s*([A-Za-z].*)""")
    private const val FLOAT_TOLERANCE = 1e-4f

    data class HotspotBuff(val stat: String, val amount: String?) {
        override fun toString(): String = if (amount == null) stat else "$stat $amount"
    }

    fun isHotspotName(name: String): Boolean = stripFormatting(name).trim() == HOTSPOT_NAME

    fun buff(perk: String): HotspotBuff? {
        val text = stripFormatting(perk).trim()
        if (text.isEmpty() || text == HOTSPOT_NAME) return null
        val match = buff.matchEntire(text)
        if (match != null) return HotspotBuff(match.groupValues[2].trim(), match.groupValues[1])
        return text.trimStart { it !in 'A'..'Z' && it !in 'a'..'z' }.takeIf(String::isNotEmpty)?.let { HotspotBuff(it, null) }
    }

    fun isPerkFor(hotspot: Vec3, perk: Vec3): Boolean =
        perk.x == hotspot.x && perk.z == hotspot.z && perk.y < hotspot.y && hotspot.y - perk.y <= PERK_MAX_DROP

    fun isWormholeParticle(count: Int, speed: Float): Boolean =
        count == WORMHOLE_PARTICLE_COUNT && abs(speed - WORMHOLE_PARTICLE_SPEED) <= FLOAT_TOLERANCE
}

internal class HotspotTracker {
    data class Sighting(val id: Int, val position: Vec3, val buff: FishingSpotsLogic.HotspotBuff?, val visible: Boolean)
    data class Hotspot(val id: Int, val position: Vec3, val buff: FishingSpotsLogic.HotspotBuff)

    sealed interface Change {
        val hotspot: Hotspot

        data class Found(override val hotspot: Hotspot) : Change
        data class Gone(override val hotspot: Hotspot) : Change
    }

    private val known = linkedMapOf<Int, Hotspot>()
    private val announced = mutableSetOf<Int>()

    val hotspots: Collection<Hotspot> get() = known.values

    fun observe(sightings: List<Sighting>, player: Vec3): List<Change> =
        observe(sightings, player) { true }

    fun observe(sightings: List<Sighting>, player: Vec3, chunkLoaded: (Vec3) -> Boolean): List<Change> = buildList {
        val present = sightings.associateBy(Sighting::id)
        val iterator = known.values.iterator()
        while (iterator.hasNext()) {
            val hotspot = iterator.next()
            if (hotspot.id in present) continue
            iterator.remove()
            if (hotspot.position.closerThan(player, FishingSpotsLogic.GONE_RANGE) && chunkLoaded(hotspot.position)) {
                add(Change.Gone(hotspot))
            }
        }
        for (sighting in sightings) {
            if (sighting.id in known || !sighting.visible) continue
            val buff = sighting.buff ?: continue
            val hotspot = Hotspot(sighting.id, sighting.position, buff)
            known[sighting.id] = hotspot
            if (announced.add(sighting.id)) add(Change.Found(hotspot))
        }
    }

    fun clear() {
        known.clear()
        announced.clear()
    }
}

internal class WormholeClusters {
    private class Cluster(var sum: Vec3, var count: Int, var lastSeen: Long) {
        val center: Vec3 get() = sum.scale(1.0 / count)
    }

    private val clusters = mutableListOf<Cluster>()

    fun particle(position: Vec3, now: Long) {
        val nearest = clusters.minByOrNull { it.center.distanceToSqr(position) }
        if (nearest == null || nearest.center.distanceToSqr(position) > CLUSTER_RANGE * CLUSTER_RANGE) {
            clusters += Cluster(position, 1, now)
            return
        }
        nearest.lastSeen = now
        if (nearest.count >= MAX_PARTICLES) return
        nearest.sum = nearest.sum.add(position)
        nearest.count++
    }

    fun visible(now: Long): List<Vec3> {
        clusters.removeAll { now - it.lastSeen > STALE_MILLIS }
        return clusters.filter { it.count >= MIN_PARTICLES }.map { it.center }
    }

    fun clear() = clusters.clear()

    private companion object {
        const val CLUSTER_RANGE = 4.0
        const val MAX_PARTICLES = 64
        const val MIN_PARTICLES = 12
        const val STALE_MILLIS = 2_000L
    }
}
