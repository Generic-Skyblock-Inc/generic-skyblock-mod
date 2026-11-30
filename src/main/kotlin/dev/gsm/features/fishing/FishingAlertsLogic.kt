package dev.gsm.features.fishing

import dev.gsm.util.stripFormatting
import kotlin.math.abs

internal object BaitSackState {
    private const val DISABLED = "Use Baits From Sacks are now disabled!"
    private const val ENABLED = "Use Baits From Sacks are now enabled!"
    private const val TOGGLE_ITEM = "Use Baits From Sacks"
    private const val CLICK_TO_DISABLE = "Click to disable!"
    private const val CLICK_TO_ENABLE = "Click to enable!"
    const val MENU_TITLE = "Bait Sack"

    fun fromChat(raw: String): Boolean? = when (clean(raw)) {
        DISABLED -> false
        ENABLED -> true
        else -> null
    }

    fun fromMenuItem(name: String, lore: List<String>): Boolean? {
        if (clean(name) != TOGGLE_ITEM) return null
        val lines = lore.map(::clean)
        return when {
            lines.any { CLICK_TO_DISABLE in it } -> true
            lines.any { CLICK_TO_ENABLE in it } -> false
            else -> null
        }
    }

    private fun clean(raw: String) = stripFormatting(raw).trim()
}

internal object FishingArmor {
    private val idPrefixes = listOf(
        "MAGMA_LORD_", "THUNDER_", "SHARK_SCALE_", "SPONGE_", "ANGLER_", "ABYSSAL_", "DIVER_", "SALMON_", "BACKWATER_",
        "SLUG_BOOTS", "MOOGMA_LEGGINGS", "FLAMING_CHESTPLATE", "TAURUS_HELMET", "TIKI_MASK", "WATER_HYDRA_HEAD",
        "FROGGLES", "RED_SWEATER", "SQUID_HAT", "BRONZE_HUNTER_", "SILVER_HUNTER_", "GOLD_HUNTER_", "DIAMOND_HUNTER_",
        "FROZEN_BLAZE_",
    )
    private val fishingStats = listOf("Sea Creature Chance:", "Fishing Speed:", "Treasure Chance:", "Trophy Chance:")
    private const val REQUIRED_PIECES = 3

    data class Piece(val id: String?, val lore: List<String>)

    fun isFishingPiece(piece: Piece): Boolean {
        val id = piece.id ?: return false
        if (idPrefixes.any(id::startsWith)) return true
        return piece.lore.any { line -> val text = stripFormatting(line); fishingStats.any { it in text } }
    }

    fun wearsFishingArmor(pieces: List<Piece>): Boolean = pieces.count(::isFishingPiece) >= REQUIRED_PIECES

    fun loreMissing(pieces: List<Piece>): Boolean = pieces.any { it.id != null && it.lore.isEmpty() }
}

internal class ArmorWarning {
    private var fingerprint: List<String?>? = null
    private var warned = false
    private var lastWarnAt: Long? = null

    fun observe(pieces: List<FishingArmor.Piece>, fishing: Boolean, now: Long): Boolean {
        val next = pieces.map(FishingArmor.Piece::id)
        if (next != fingerprint) {
            fingerprint = next
            warned = false
        }
        if (!fishing || warned || FishingArmor.loreMissing(pieces) || FishingArmor.wearsFishingArmor(pieces)) return false
        if (lastWarnAt?.let { now - it < COOLDOWN_MS } == true) return false
        warned = true
        lastWarnAt = now
        return true
    }

    fun clear() {
        fingerprint = null
        warned = false
        lastWarnAt = null
    }

    private companion object {
        const val COOLDOWN_MS = 5_000L
    }
}

internal object SaltAlerts {
    private val expired = Regex("""SALT: Your (.+?) has expired!""")

    fun expiredSalt(raw: String): String? =
        expired.matchEntire(stripFormatting(raw).trim())?.groupValues?.get(1)?.trim()?.takeIf(String::isNotEmpty)
}

internal enum class DayPhase { DAY, NIGHT }

internal class DayNightWatch {
    private var announced: DayPhase? = null

    fun update(scoreboard: List<String>): DayPhase? {
        val line = scoreboard.map { stripFormatting(it).trim() }.firstOrNull(timeLine::matches) ?: return null
        val phase = when {
            line.startsWith(DAY_START, ignoreCase = true) -> DayPhase.DAY
            line.startsWith(NIGHT_START, ignoreCase = true) -> DayPhase.NIGHT
            else -> {
                announced = null
                return null
            }
        }
        if (phase == announced) return null
        announced = phase
        return phase
    }

    fun clear() {
        announced = null
    }

    private companion object {
        val timeLine = Regex("""\d{1,2}:\d{2}(?:am|pm)\b.*""", RegexOption.IGNORE_CASE)
        const val DAY_START = "6:00am"
        const val NIGHT_START = "7:00pm"
    }
}

internal class AirWatch {
    private var warned = false

    fun update(air: Int, maxAir: Int): Boolean {
        if (maxAir <= 0) return false
        if (air * 100.0 / maxAir > THRESHOLD_PERCENT) {
            warned = false
            return false
        }
        if (warned) return false
        warned = true
        return true
    }

    fun clear() {
        warned = false
    }

    private companion object {
        const val THRESHOLD_PERCENT = 15.0
    }
}

internal object PetLevels {
    data class Maxed(val pet: String, val level: Int)

    private val levelUp = Regex("""Your (.+?) leveled up to level (\d+)!""")
    private val dragons = listOf("Golden Dragon", "Rose Dragon", "Jade Dragon")
    private const val MAX_LEVEL = 100
    private const val DRAGON_MAX_LEVEL = 200

    fun maxed(raw: String): Maxed? {
        val match = levelUp.matchEntire(stripFormatting(raw).trim()) ?: return null
        val pet = match.groupValues[1].trim()
        val level = match.groupValues[2].toIntOrNull() ?: return null
        val max = if (dragons.any { it in pet }) DRAGON_MAX_LEVEL else MAX_LEVEL
        return Maxed(pet, level).takeIf { level == max }
    }

    fun petType(pet: String): String = pet.uppercase().replace("'", "").replace(Regex("""[^A-Z0-9]+"""), "_").trim('_')

    fun maxedMarketId(levelOneId: String, level: Int): String = "$levelOneId+$level"
}

internal object NessieRoutes {
    const val DRIPTOAD_DELVE = "driptoad delve"
    const val JADE_DRAGON = "jade dragon"
    private const val ENTRANCE_RADIUS = 5.0

    private data class Point(val x: Double, val y: Double, val z: Double)

    private val driptoad = listOf(
        Point(-663.0, 71.0, 12.0), Point(-665.0, 71.0, 20.0), Point(-666.0, 69.0, 17.0), Point(-675.0, 63.0, 40.0),
        Point(-674.0, 81.0, 44.0), Point(-680.0, 70.0, 51.0), Point(-674.0, 59.0, 30.0), Point(-675.0, 62.0, 39.0),
        Point(-678.0, 65.0, 47.0), Point(-682.0, 68.0, 54.0), Point(-686.0, 74.0, 60.0),
    )
    private val jadeDragon = listOf(
        Point(-660.0, 71.0, 0.0), Point(-637.0, 60.0, -7.0), Point(-660.0, 68.0, -2.0), Point(-656.0, 55.0, -12.0),
        Point(-648.0, 54.0, -13.0), Point(-640.0, 53.0, -10.0), Point(-638.0, 51.0, -4.0), Point(-634.0, 50.0, -10.0),
        Point(-627.0, 50.0, -5.0), Point(-620.0, 48.0, 5.0), Point(-620.0, 47.0, 13.0), Point(-626.0, 47.0, 19.0),
        Point(-636.0, 47.0, 7.0), Point(-640.0, 45.0, 13.0), Point(-644.0, 44.0, 15.0),
    )

    fun destination(x: Double, y: Double, z: Double): String? = when {
        driptoad.any { it.near(x, y, z) } -> DRIPTOAD_DELVE
        jadeDragon.any { it.near(x, y, z) } -> JADE_DRAGON
        else -> null
    }

    private fun Point.near(px: Double, py: Double, pz: Double): Boolean {
        val dx = x - px
        val dy = y - py
        val dz = z - pz
        return dx * dx + dy * dy + dz * dz <= ENTRANCE_RADIUS * ENTRANCE_RADIUS
    }
}

internal class NessieWatch {
    private val tracked = mutableMapOf<Int, Long>()
    private val announced = mutableSetOf<Int>()

    fun seen(id: Int, now: Long) {
        tracked.putIfAbsent(id, now)
    }

    val ids: Set<Int> get() = tracked.keys

    fun arrived(id: Int, destination: String?, now: Long): Boolean {
        tracked.entries.removeIf { now - it.value > EXPIRY_MS }
        announced.retainAll(tracked.keys)
        return destination != null && id in tracked && announced.add(id)
    }

    fun clear() {
        tracked.clear()
        announced.clear()
    }

    private companion object {
        const val EXPIRY_MS = 360_000L
    }
}

internal object ReindrakeSummons {
    data class Summon(val player: String, val double: Boolean)

    private val summoned = Regex("""WOAH! (.+?) summoned (a|TWO) Reindrakes? from the depths!""", RegexOption.IGNORE_CASE)
    private val rank = Regex("""^\[[^]]+]\s*""")

    fun parse(raw: String): Summon? {
        val match = summoned.matchEntire(stripFormatting(raw).trim()) ?: return null
        return Summon(match.groupValues[1].replace(rank, "").trim(), match.groupValues[2].equals("two", ignoreCase = true))
    }
}

internal object ChumBucketState {
    data class Stand(val id: Int, val name: String?, val x: Double, val z: Double)

    const val PICKED_UP = "Automatically picked up the Chum Bucket you left back there!"
    private val title = Regex("""(.+)'s Chum(?:cap)? Bucket""")
    private val chums = Regex("""(\d+)/(\d+) Chums""")
    private const val COLUMN_TOLERANCE = 0.2

    fun pickedUp(raw: String): Boolean = clean(raw) == PICKED_UP

    fun fullOwnBuckets(stands: List<Stand>, playerName: String): Set<Int> {
        val own = stands.filter { stand ->
            stand.name?.let { title.matchEntire(clean(it))?.groupValues?.get(1) }
                ?.substringAfterLast(' ')?.equals(playerName, ignoreCase = true) == true
        }
        return own.filter { bucket ->
            stands.any { stand ->
                abs(stand.x - bucket.x) <= COLUMN_TOLERANCE && abs(stand.z - bucket.z) <= COLUMN_TOLERANCE &&
                    stand.name?.let { chums.matchEntire(clean(it)) }?.let { full(it) } == true
            }
        }.mapTo(HashSet(), Stand::id)
    }

    private fun full(match: MatchResult): Boolean {
        val have = match.groupValues[1].toIntOrNull() ?: return false
        val need = match.groupValues[2].toIntOrNull() ?: return false
        return need > 0 && have >= need
    }

    private fun clean(raw: String) = stripFormatting(raw).trim().replace('’', '\'')
}
