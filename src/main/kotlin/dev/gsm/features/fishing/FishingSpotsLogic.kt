package dev.gsm.features.fishing

import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.stripFormatting
import net.minecraft.world.phys.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

internal object FishingSpotsLogic {
    const val GONE_RANGE = 30.0
    const val HOTSPOT_RADIUS = 5.0
    const val WORMHOLE_RADIUS = 3.0

    private const val HOTSPOT_NAME = "HOTSPOT"
    private const val PERK_MAX_DROP = 1.0
    private const val WORMHOLE_PARTICLE_COUNT = 5
    private const val WORMHOLE_PARTICLE_SPEED = 0.25f

    private val buff = Regex("""([+-]?[\d.,]+%?)\s*[^A-Za-z]*\s*([A-Za-z].*)""")
    private const val FLOAT_TOLERANCE = 1e-4f

    private val fixedHotspots: Map<SkyBlockIsland, List<Vec3>> = mapOf(
        SkyBlockIsland.HUB to listOf(
            Vec3(120.5, 68.0, -78.5), Vec3(45.5, 68.0, -140.5), Vec3(-45.5, 68.0, -145.5),
            Vec3(-165.5, 70.0, -55.5), Vec3(145.5, 70.0, 55.5),
        ),
        SkyBlockIsland.SPIDERS_DEN to listOf(
            Vec3(-210.5, 72.0, -295.5), Vec3(-265.5, 72.0, -250.5), Vec3(-195.5, 72.0, -190.5),
            Vec3(-325.5, 72.0, -325.5), Vec3(-370.5, 72.0, -230.5),
        ),
        SkyBlockIsland.CRIMSON_ISLE to listOf(
            Vec3(-395.5, 81.0, -495.5), Vec3(-495.5, 81.0, -535.5), Vec3(-565.5, 81.0, -645.5),
            Vec3(-355.5, 81.0, -745.5), Vec3(-215.5, 81.0, -670.5), Vec3(-185.5, 81.0, -515.5),
            Vec3(-455.5, 81.0, -830.5), Vec3(-625.5, 81.0, -775.5), Vec3(-285.5, 81.0, -885.5),
        ),
        SkyBlockIsland.BACKWATER_BAYOU to listOf(
            Vec3(-25.5, 67.0, -55.5), Vec3(40.5, 67.0, -80.5), Vec3(75.5, 67.0, 20.5),
            Vec3(-65.5, 67.0, 40.5), Vec3(10.5, 67.0, 95.5),
        ),
        SkyBlockIsland.LOTUS_ATOLL to listOf(
            Vec3(-60.5, 68.0, -60.5), Vec3(60.5, 68.0, -60.5), Vec3(60.5, 68.0, 60.5), Vec3(-60.5, 68.0, 60.5),
        ),
        SkyBlockIsland.TORRHUS_CANYON to listOf(
            Vec3(-45.5, 70.0, -35.5), Vec3(55.5, 70.0, -55.5), Vec3(35.5, 70.0, 65.5), Vec3(-70.5, 70.0, 50.5),
        ),
    )

    fun knownHotspots(island: SkyBlockIsland): List<Vec3> = fixedHotspots[island].orEmpty()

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

    fun expireAndReportGone(now: Long, player: Vec3): List<Vec3> {
        val gone = mutableListOf<Vec3>()
        val iterator = clusters.iterator()
        while (iterator.hasNext()) {
            val cluster = iterator.next()
            if (now - cluster.lastSeen <= STALE_MILLIS) continue
            if (cluster.count >= MIN_PARTICLES && cluster.center.closerThan(player, FishingSpotsLogic.GONE_RANGE)) {
                gone += cluster.center
            }
            iterator.remove()
        }
        return gone
    }

    fun clear() = clusters.clear()

    private companion object {
        const val CLUSTER_RANGE = 4.0
        const val MAX_PARTICLES = 64
        const val MIN_PARTICLES = 12
        const val STALE_MILLIS = 2_000L
    }
}

internal data class RadarPrediction(val origin: Vec3, val end: Vec3, val predictedHotspot: Vec3?, val createdAt: Long)

internal class HotspotRadarGuesser {
    private val samples = mutableListOf<Vec3>()
    private var armedUntilMs = 0L
    private var lastPrediction: RadarPrediction? = null

    fun arm(nowMs: Long) {
        armedUntilMs = nowMs + ARM_WINDOW_MS
        samples.clear()
    }

    fun isArmed(nowMs: Long): Boolean = nowMs <= armedUntilMs

    fun observeParticle(playerEye: Vec3, point: Vec3, island: SkyBlockIsland, nowMs: Long): Boolean {
        if (!isArmed(nowMs)) return false
        val distSq = playerEye.distanceToSqr(point)
        if (distSq > MAX_SAMPLE_DIST_SQ) return false
        if (samples.isEmpty()) {
            if (distSq > FIRST_SAMPLE_MAX_DIST_SQ) return false
        } else {
            val prev = samples.last()
            if (prev.distanceToSqr(point) > MAX_STEP_DIST_SQ) return false
        }
        samples += point
        if (samples.size >= 2) {
            val start = samples.first()
            val farthest = samples.maxBy { it.distanceToSqr(start) }
            val dir = farthest.subtract(start)
            val len = dir.length()
            if (len >= 1.0) {
                val unit = dir.scale(1.0 / len)
                val predicted = bestHotspotAlongRay(start, unit, FishingSpotsLogic.knownHotspots(island))
                val rayEnd = predicted ?: start.add(unit.scale(maxOf(len, 40.0)))
                lastPrediction = RadarPrediction(start, rayEnd, predicted, nowMs)
            }
        }
        return true
    }

    fun activePrediction(nowMs: Long, maxAgeMs: Long = 12_000L): RadarPrediction? {
        val current = lastPrediction ?: return null
        if (nowMs - current.createdAt > maxAgeMs) {
            lastPrediction = null
            return null
        }
        return current
    }

    fun clear() {
        samples.clear()
        armedUntilMs = 0L
        lastPrediction = null
    }

    companion object {
        private const val ARM_WINDOW_MS = 3_500L
        private const val MAX_SAMPLE_DIST_SQ = 48.0 * 48.0
        private const val FIRST_SAMPLE_MAX_DIST_SQ = 12.0 * 12.0
        private const val MAX_STEP_DIST_SQ = 16.0 * 16.0
        private const val MAX_RAY_ERROR = 28.0

        fun bestHotspotAlongRay(origin: Vec3, unitDir: Vec3, candidates: List<Vec3>): Vec3? {
            if (candidates.isEmpty()) return null
            val horizontalDir = Vec3(unitDir.x, 0.0, unitDir.z)
            val hLen = sqrt(horizontalDir.x * horizontalDir.x + horizontalDir.z * horizontalDir.z)
            if (hLen < 1e-4) return null
            val hx = horizontalDir.x / hLen
            val hz = horizontalDir.z / hLen
            return candidates.mapNotNull { candidate ->
                val dx = candidate.x - origin.x
                val dz = candidate.z - origin.z
                val along = dx * hx + dz * hz
                if (along <= 4.0) return@mapNotNull null
                val perp = abs(dx * hz - dz * hx)
                if (perp > MAX_RAY_ERROR) return@mapNotNull null
                candidate to perp
            }.minByOrNull { it.second }?.first
        }
    }
}
