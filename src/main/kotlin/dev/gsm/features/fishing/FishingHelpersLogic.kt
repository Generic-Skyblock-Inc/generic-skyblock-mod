package dev.gsm.features.fishing

import dev.gsm.util.stripFormatting
import net.minecraft.resources.Identifier
import net.minecraft.world.phys.Vec3
import java.util.UUID
import kotlin.math.abs

internal object FishingHelpersLogic {
    const val GEYSER_SURFACE_Y = 118.0
    const val GEYSER_HALF_WIDTH = 2.0
    const val GEYSER_RENDER_RANGE = 96.0
    const val GEYSER_AREA = "Blazing Volcano"
    const val TOTEM_RADIUS = 16.0
    const val TOTEM_SCAN_RANGE = 100.0
    const val TOTEM_LABEL_RANGE = 2.0

    private const val GEYSER_PARTICLE_COUNT = 15
    private const val GEYSER_PARTICLE_SPEED = 0.05f
    private const val GEYSER_SPREAD_XZ = 0.1f
    private const val GEYSER_SPREAD_Y = 0.6f
    private const val FLOAT_TOLERANCE = 1e-4f
    private const val GEYSER_HIDE_RANGE = 3.0

    private const val TOTEM_NAME = "Totem of Corruption"
    private val totemRemaining = Regex("""Remaining: (?:(\d+)m )?(\d+)s""")
    private val totemOwner = Regex("""Owner: (.+)""")

    fun isGeyserParticle(count: Int, speed: Float, spreadX: Float, spreadY: Float, spreadZ: Float): Boolean =
        count == GEYSER_PARTICLE_COUNT && near(speed, GEYSER_PARTICLE_SPEED) && near(spreadX, GEYSER_SPREAD_XZ) &&
            near(spreadY, GEYSER_SPREAD_Y) && near(spreadZ, GEYSER_SPREAD_XZ)

    fun hidesGeyserParticle(geyser: Vec3, bobber: Vec3, particle: Vec3): Boolean =
        bobber.closerThan(geyser, GEYSER_HIDE_RANGE) && particle.closerThan(geyser, GEYSER_HIDE_RANGE)

    fun isTotem(name: String): Boolean = clean(name) == TOTEM_NAME

    fun totemRemainingMillis(name: String): Long? {
        val match = totemRemaining.matchEntire(clean(name)) ?: return null
        val minutes = match.groupValues[1].toLongOrNull() ?: 0L
        val seconds = match.groupValues[2].toLongOrNull() ?: return null
        return (minutes * 60 + seconds) * 1_000
    }

    fun totemOwner(name: String): String? =
        totemOwner.matchEntire(clean(name))?.groupValues?.get(1)?.trim()?.takeIf(String::isNotEmpty)

    data class Totem(val id: UUID, val distance: Double, val remainingMillis: Long, val owner: String)

    fun shownTotem(totems: List<Totem>, playerName: String?, maxDistance: Double): Totem? {
        val inRange = totems.filter { it.distance <= maxDistance }
        return inRange.firstOrNull { playerName != null && it.owner.equals(playerName, true) }
            ?: inRange.minByOrNull(Totem::distance)
    }

    class TotemWarnings {
        private val warned = mutableSetOf<UUID>()

        fun due(totems: List<Totem>, warnMillis: Long, maxDistance: Double): List<Totem> {
            warned.retainAll(totems.mapTo(mutableSetOf(), Totem::id))
            if (warnMillis <= 0) return emptyList()
            return totems.filter { it.distance <= maxDistance && it.remainingMillis <= warnMillis && warned.add(it.id) }
        }

        fun clear() = warned.clear()
    }

    enum class GoldenFishMessage { SPAWN, INTERACT, WEAK, DESPAWN, CAUGHT }

    private val goldenFishMessages = mapOf(
        "You spot a Golden Fish surface from beneath the lava!" to GoldenFishMessage.SPAWN,
        "The Golden Fish escapes your hook but looks weakened." to GoldenFishMessage.INTERACT,
        "The Golden Fish is weak!" to GoldenFishMessage.WEAK,
        "The Golden Fish swims back beneath the lava..." to GoldenFishMessage.DESPAWN,
    )
    private val goldenFishTrophy = Regex("""(?:\uE02A\s*)?TROPHY FISH!\s+You caught\s+(?:an?\s+)?Golden Fish\s+(?:BRONZE|SILVER|GOLD|DIAMOND)\s*[.!]?(?:\s*\(.+\)[.!]?)?""")

    fun goldenFishMessage(raw: String): GoldenFishMessage? {
        val text = clean(raw)
        return goldenFishMessages[text] ?: GoldenFishMessage.CAUGHT.takeIf { goldenFishTrophy.matches(text) }
    }

    sealed interface GoldenFishStatus {
        data object NotFishing : GoldenFishStatus
        data class Cooldown(val remainingMillis: Long) : GoldenFishStatus
        data class Possible(val sinceMillis: Long, val chance: Double) : GoldenFishStatus
        data class Spawned(val interactions: Int, val despawnMillis: Long) : GoldenFishStatus
    }

    class GoldenFishTimer {
        var lastSpawnAt: Long? = null
            private set
        var lastThrowAt: Long? = null
            private set
        private var windowStart: Long? = null
        private var despawnAt: Long? = null
        private var interactions = 0
        private var throwWarned = false

        fun rodInLava(now: Long) {
            lastThrowAt = now
            throwWarned = false
            if (windowStart == null) windowStart = now
        }

        fun message(message: GoldenFishMessage, now: Long) {
            when (message) {
                GoldenFishMessage.SPAWN -> {
                    lastSpawnAt = now
                    interactions = 0
                    despawnAt = now + DESPAWN_MILLIS
                }
                GoldenFishMessage.INTERACT -> {
                    interactions++
                    despawnAt = now + DESPAWN_MILLIS
                }
                GoldenFishMessage.WEAK -> despawnAt = now + DESPAWN_MILLIS
                GoldenFishMessage.DESPAWN, GoldenFishMessage.CAUGHT -> {
                    windowStart = now
                    despawnAt = null
                    interactions = 0
                }
            }
        }

        fun tick(now: Long) {
            despawnAt?.let { if (now >= it) message(GoldenFishMessage.DESPAWN, it) }
            val thrown = lastThrowAt ?: return
            if (now - thrown > MAX_THROW_MILLIS) {
                lastThrowAt = null
                windowStart = null
            }
        }

        fun throwWarningDue(now: Long, warnMillis: Long): Boolean {
            val thrown = lastThrowAt ?: return false
            if (throwWarned || warnMillis <= 0 || thrown + MAX_THROW_MILLIS - now > warnMillis) return false
            throwWarned = true
            return true
        }

        fun throwExpiresInMillis(now: Long): Long? = lastThrowAt?.let { it + MAX_THROW_MILLIS - now }

        fun status(now: Long, goldfinLevel: Int): GoldenFishStatus {
            despawnAt?.let { return GoldenFishStatus.Spawned(interactions, (it - now).coerceAtLeast(0)) }
            val start = windowStart ?: return GoldenFishStatus.NotFishing
            val reduction = goldfinLevel.coerceAtLeast(0) * GOLDFIN_REDUCTION_MILLIS
            val earliest = start + MIN_SPAWN_MILLIS - reduction
            if (now < earliest) return GoldenFishStatus.Cooldown(earliest - now)
            val since = now - earliest
            val chance = (since.toDouble() / (MAX_SPAWN_MILLIS - MIN_SPAWN_MILLIS)).coerceAtMost(1.0)
            return GoldenFishStatus.Possible(since, chance)
        }

        fun reset() {
            lastSpawnAt = null
            lastThrowAt = null
            windowStart = null
            despawnAt = null
            interactions = 0
            throwWarned = false
        }
    }

    const val GOLDEN_FISH_MAX_INTERACTIONS = 3
    const val MAX_THROW_MILLIS = 180_000L
    private const val DESPAWN_MILLIS = 60_000L
    private const val MIN_SPAWN_MILLIS = 480_000L
    private const val MAX_SPAWN_MILLIS = 720_000L
    private const val GOLDFIN_REDUCTION_MILLIS = 30_000L

    private fun near(value: Float, expected: Float) = abs(value - expected) <= FLOAT_TOLERANCE

    private fun clean(raw: String) = stripFormatting(raw).trim()
}

internal object ChumBuckets {
    data class Stand(val id: Int, val name: String?, val x: Double, val z: Double, val bucket: Boolean)

    private val title = Regex("""(.+)'s Chum(?:cap)? Bucket""")
    private val chums = Regex("""\d+/\d+ Chums""")
    private val buckets = setOf("Empty Chum Bucket", "Empty Chumcap Bucket")
    private const val COLUMN_TOLERANCE = 0.2

    fun isBucket(headItemName: String): Boolean = stripFormatting(headItemName).trim() in buckets

    fun hidden(stands: List<Stand>, playerName: String): Set<Int> {
        val titles = stands.filter { stand ->
            val owner = stand.name?.let { title.matchEntire(clean(it))?.groupValues?.get(1) } ?: return@filter false
            !owner.substringAfterLast(' ').equals(playerName, true)
        }
        if (titles.isEmpty()) return emptySet()
        return stands.filter { stand ->
            stand in titles || titles.any { it.sameColumn(stand) } &&
                (stand.bucket || stand.name?.let { chums.matches(clean(it)) } == true)
        }.mapTo(HashSet(), Stand::id)
    }

    private fun Stand.sameColumn(other: Stand) = abs(x - other.x) <= COLUMN_TOLERANCE && abs(z - other.z) <= COLUMN_TOLERANCE

    private fun clean(raw: String) = stripFormatting(raw).trim().replace('’', '\'')
}

internal object FishingMutes {
    private val jadeDragonAreas = setOf("Dragon's Lair", "Murkwater Depths")
    private const val DRAGON_SOUND_PREFIX = "entity.ender_dragon."
    private const val GIFT_SOUND = "item.totem.use"
    private const val GIFT_VOLUME = 0.5f
    private const val TADGANG = "Tadgang"
    private const val TADGANG_LEVEL = "[Lv1]"

    fun isJadeDragonSound(sound: Identifier, area: String?): Boolean =
        area?.replace('’', '\'') in jadeDragonAreas && sound.namespace == Identifier.DEFAULT_NAMESPACE &&
            sound.path.startsWith(DRAGON_SOUND_PREFIX)

    fun isGiftSound(sound: Identifier): Boolean = sound.namespace == Identifier.DEFAULT_NAMESPACE && sound.path == GIFT_SOUND

    fun isGiftVolume(volume: Float): Boolean = volume == GIFT_VOLUME

    fun isTadgangNametag(name: String): Boolean {
        val text = stripFormatting(name)
        return TADGANG in text && TADGANG_LEVEL in text
    }
}
