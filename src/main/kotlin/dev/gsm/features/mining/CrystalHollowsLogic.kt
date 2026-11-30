package dev.gsm.features.mining

import dev.gsm.features.render.WaypointParser
import dev.gsm.features.render.WaypointParser.Position
import dev.gsm.util.stripFormatting
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import kotlin.math.abs

internal object CrystalHollowsLogic {
    enum class HollowsLocation(val label: String, val color: Int, val keywords: Set<String>) {
        JUNGLE_TEMPLE("Jungle Temple", 0xFFAA00AA.toInt(), setOf("temple")),
        MINES_OF_DIVAN("Mines of Divan", 0xFF55FF55.toInt(), setOf("divan")),
        GOBLIN_QUEENS_DEN("Goblin Queen's Den", 0xFFFFAA00.toInt(), setOf("queen", "queens", "den")),
        LOST_PRECURSOR_CITY("Lost Precursor City", 0xFF55FFFF.toInt(), setOf("precursor", "city")),
        KHAZAD_DUM("Khazad-dûm", 0xFFFFFF55.toInt(), setOf("khazad", "dum", "dûm", "bal")),
        FAIRY_GROTTO("Fairy Grotto", 0xFFFF77DD.toInt(), setOf("fairy", "grotto")),
        DRAGONS_LAIR("Dragon's Lair", 0xFFFFD700.toInt(), setOf("dragon", "lair")),
        CORLEONE("Corleone", 0xFFFFFFFF.toInt(), setOf("corleone", "corl")),
        KING_YOLKAR("King Yolkar", 0xFFFF5555.toInt(), setOf("yolkar", "king")),
        ODAWA("Odawa", 0xFFFF55FF.toInt(), setOf("odawa")),
        KEY_GUARDIAN("Key Guardian", 0xFFAAAAAA.toInt(), setOf("guardian")),
        XALX("Xalx", 0xFF00AA00.toInt(), setOf("xalx")),
        UNKNOWN("Unknown", 0xFFFFFFFF.toInt(), emptySet()),
    }

    data class Marker(val location: HollowsLocation, val position: Position, val verified: Boolean)

    data class SharedLocation(val location: HollowsLocation, val position: Position)

    private val areaLocations = listOf(
        HollowsLocation.JUNGLE_TEMPLE, HollowsLocation.MINES_OF_DIVAN, HollowsLocation.GOBLIN_QUEENS_DEN,
        HollowsLocation.LOST_PRECURSOR_CITY, HollowsLocation.KHAZAD_DUM, HollowsLocation.FAIRY_GROTTO,
        HollowsLocation.DRAGONS_LAIR,
    ).associateBy { normalize(it.label) }
    private val npcLocations = mapOf(
        "[NPC] Kalhuiki Door Guardian:" to HollowsLocation.JUNGLE_TEMPLE,
        "[NPC] Golden Dragon:" to HollowsLocation.DRAGONS_LAIR,
        "[NPC] King Yolkar:" to HollowsLocation.KING_YOLKAR,
        "[NPC] Odawa:" to HollowsLocation.ODAWA,
        "[NPC] Xalx:" to HollowsLocation.XALX,
    )
    private val crystalLocations = mapOf(
        "Jade" to HollowsLocation.MINES_OF_DIVAN,
        "Amber" to HollowsLocation.GOBLIN_QUEENS_DEN,
        "Sapphire" to HollowsLocation.LOST_PRECURSOR_CITY,
        "Topaz" to HollowsLocation.KHAZAD_DUM,
    )
    private val crystalFound = Regex("""✦\h*CRYSTAL FOUND\h*\([1-5]/5\)""")
    private val crystalName = Regex("""([A-Za-z]+) Crystal""")
    private val bareTriple = Regex("""(?<![\d.-])(\d{3})(?:\h*,\h*|\h+)(\d{2,3})(?:\h*,\h*|\h+)(\d{3})(?![\d.])""")
    private val words = Regex("""[^\p{L}]+""")
    private const val OWN_MESSAGE_PREFIX = "GSM · "
    private const val UNKNOWN_REPLACE_DISTANCE = 50

    fun inHollows(x: Double, y: Double, z: Double): Boolean =
        x in 202.0..824.0 && z in 202.0..824.0 && y in 31.0..189.0

    fun inHollows(position: Position): Boolean =
        inHollows(position.x.toDouble(), position.y.toDouble(), position.z.toDouble())

    fun locationForArea(area: String?): HollowsLocation? = area?.let { areaLocations[normalize(it)] }

    fun locationForNpc(raw: String): HollowsLocation? {
        val line = clean(raw)
        return npcLocations.entries.firstOrNull { line.startsWith(it.key) }?.value
    }

    fun keywordLocation(text: String): HollowsLocation? {
        val tokens = normalize(text).split(words).filter(String::isNotEmpty).toSet()
        return HollowsLocation.entries.firstOrNull { location -> location.keywords.any(tokens::contains) }
    }

    fun sharedLocation(raw: String, now: Long): SharedLocation? {
        val line = clean(raw)
        if (line.startsWith(OWN_MESSAGE_PREFIX)) return null
        val separator = line.indexOf(": ")
        if (separator < 0) return null
        val body = line.substring(separator + 2)
        val position = WaypointParser.parse(line, now)?.position ?: bareTriple.find(body)?.let { match ->
            val (x, y, z) = match.destructured
            Position(x.toInt(), y.toInt(), z.toInt())
        } ?: return null
        if (!inHollows(position)) return null
        val location = keywordLocation(body.replace(Regex("""[+-]?\d+"""), " ")) ?: return null
        return SharedLocation(location, position)
    }

    class CrystalChatReader {
        private var awaitingCrystalName = false

        fun read(raw: String): List<HollowsLocation> = buildList {
            for (line in raw.lineSequence().map(::clean).filter(String::isNotEmpty)) {
                locationForNpc(line)?.let(::add)
                if (awaitingCrystalName) {
                    crystalName.matchEntire(line)?.groupValues?.get(1)?.let(crystalLocations::get)?.let(::add)
                }
                awaitingCrystalName = crystalFound.matches(line)
            }
        }

        fun clear() {
            awaitingCrystalName = false
        }
    }

    class LocationStore {
        private val markers = linkedMapOf<HollowsLocation, Marker>()

        val all: List<Marker> get() = markers.values.toList()

        operator fun get(location: HollowsLocation): Marker? = markers[location]

        fun discover(location: HollowsLocation, position: Position): Boolean {
            if (markers[location]?.verified == true) return false
            put(Marker(location, position, verified = true))
            return true
        }

        fun suggest(location: HollowsLocation, position: Position): Boolean {
            if (location in markers) return false
            put(Marker(location, position, verified = false))
            return true
        }

        fun estimate(location: HollowsLocation, position: Position): Boolean {
            if (markers[location]?.verified == true) return false
            put(Marker(location, position, verified = false))
            return true
        }

        fun clear() {
            markers.clear()
        }

        private fun put(marker: Marker) {
            if (marker.location != HollowsLocation.UNKNOWN) {
                markers[HollowsLocation.UNKNOWN]?.let { unknown ->
                    if (distanceSquared(unknown.position, marker.position) < UNKNOWN_REPLACE_DISTANCE * UNKNOWN_REPLACE_DISTANCE) {
                        markers.remove(HollowsLocation.UNKNOWN)
                    }
                }
            }
            markers[marker.location] = marker
        }
    }

    enum class Zone(val crystal: String?, val minX: Int, val maxX: Int, val minY: Int, val maxY: Int, val minZ: Int, val maxZ: Int) {
        CRYSTAL_NUCLEUS(null, 462, 564, 63, 181, 461, 565),
        JUNGLE("Amethyst", 201, 513, 63, 189, 201, 513),
        MITHRIL_DEPOSITS("Jade", 512, 824, 63, 189, 201, 513),
        GOBLIN_HOLDOUT("Amber", 201, 513, 63, 189, 512, 824),
        PRECURSOR_REMNANTS("Sapphire", 512, 824, 63, 189, 512, 824),
        MAGMA_FIELDS("Topaz", 201, 824, 30, 64, 201, 824);

        fun contains(point: Vec3, horizontalMargin: Double = 0.0): Boolean =
            point.x in minX - horizontalMargin..maxX + horizontalMargin &&
                point.y in minY.toDouble()..maxY.toDouble() &&
                point.z in minZ - horizontalMargin..maxZ + horizontalMargin

        companion object {
            fun of(point: Vec3): Zone = when {
                point.y < MAGMA_FIELDS.maxY && MAGMA_FIELDS.contains(point) -> MAGMA_FIELDS
                CRYSTAL_NUCLEUS.contains(point) -> CRYSTAL_NUCLEUS
                else -> listOf(JUNGLE, MITHRIL_DEPOSITS, GOBLIN_HOLDOUT, PRECURSOR_REMNANTS).firstOrNull { it.contains(point) }
                    ?: CRYSTAL_NUCLEUS
            }
        }
    }

    data class Barrier(val crystal: String, val color: Int, val box: AABB)

    val nucleusBarriers = listOf(
        Barrier("Amber", 0xFFFFAA00.toInt(), AABB(474.0, 111.0, 524.0, 486.0, 125.0, 536.0)),
        Barrier("Amethyst", 0xFFAA00AA.toInt(), AABB(474.0, 111.0, 492.0, 486.0, 125.0, 504.0)),
        Barrier("Topaz", 0xFFFFFF55.toInt(), AABB(508.0, 111.0, 473.0, 520.0, 125.0, 485.0)),
        Barrier("Jade", 0xFF55FF55.toInt(), AABB(542.0, 111.0, 492.0, 554.0, 125.0, 504.0)),
        Barrier("Sapphire", 0xFF5555FF.toInt(), AABB(542.0, 111.0, 524.0, 554.0, 125.0, 536.0)),
    )

    fun zoneBox(zone: Zone): AABB = AABB(
        zone.minX.toDouble(), zone.minY.toDouble(), zone.minZ.toDouble(),
        zone.maxX.toDouble(), zone.maxY.toDouble(), zone.maxZ.toDouble(),
    )

    fun zoneColor(zone: Zone): Int = when (zone) {
        Zone.CRYSTAL_NUCLEUS -> 0xFFFFFFFF.toInt()
        Zone.JUNGLE -> 0xFFFF55FF.toInt()
        Zone.MITHRIL_DEPOSITS -> 0xFF55FF55.toInt()
        Zone.GOBLIN_HOLDOUT -> 0xFFFFAA00.toInt()
        Zone.PRECURSOR_REMNANTS -> 0xFF5555FF.toInt()
        Zone.MAGMA_FIELDS -> 0xFFFF5555.toInt()
    }

    data class CompassContext(val crystalFound: Boolean, val hasJungleKey: Boolean, val hasKingsScent: Boolean)

    fun compassTarget(zone: Zone, context: CompassContext): HollowsLocation {
        if (context.crystalFound) return HollowsLocation.UNKNOWN
        return when (zone) {
            Zone.JUNGLE -> if (context.hasJungleKey) HollowsLocation.JUNGLE_TEMPLE else HollowsLocation.ODAWA
            Zone.MITHRIL_DEPOSITS -> HollowsLocation.MINES_OF_DIVAN
            Zone.GOBLIN_HOLDOUT -> if (context.hasKingsScent) HollowsLocation.GOBLIN_QUEENS_DEN else HollowsLocation.KING_YOLKAR
            Zone.PRECURSOR_REMNANTS -> HollowsLocation.LOST_PRECURSOR_CITY
            Zone.MAGMA_FIELDS -> HollowsLocation.KHAZAD_DUM
            Zone.CRYSTAL_NUCLEUS -> HollowsLocation.UNKNOWN
        }
    }

    fun crystalFound(tabLines: List<String>, crystal: String): Boolean {
        val row = tabLines.map(::clean).firstOrNull { it.startsWith("$crystal:", ignoreCase = true) } ?: return false
        return !row.contains("Not Found", ignoreCase = true)
    }

    fun hasKingsScent(tabLines: List<String>): Boolean = tabLines.any { clean(it).startsWith("King's Scent") }

    val jungleTempleDoorOffset = Vec3(-57.0, 36.0, -21.0)

    fun isCompassFailure(raw: String): Boolean = clean(raw) == "The Wishing Compass can't seem to locate anything!"

    fun intersect(firstStart: Vec3, firstDirection: Vec3, secondStart: Vec3, secondDirection: Vec3, tolerance: Double = 5.0): Vec3? {
        val offset = firstStart.subtract(secondStart)
        val a = firstDirection.dot(firstDirection)
        val b = firstDirection.dot(secondDirection)
        val c = secondDirection.dot(secondDirection)
        val d = firstDirection.dot(offset)
        val e = secondDirection.dot(offset)
        val denominator = a * c - b * b
        if (a < 1e-9 || c < 1e-9 || abs(denominator) < 1e-9 * a * c) return null
        val t = (b * e - c * d) / denominator
        val s = (a * e - b * d) / denominator
        if (t < 0 || s < 0) return null
        val first = firstStart.add(firstDirection.scale(t))
        val second = secondStart.add(secondDirection.scale(s))
        if (first.distanceTo(second) > tolerance) return null
        return first.add(second).scale(0.5)
    }

    enum class UseOutcome(val cancelsUse: Boolean) {
        FIRST_STARTED(false),
        SECOND_STARTED(false),
        IN_NUCLEUS(true),
        TOO_CLOSE(true),
        STILL_READING(true),
        RESTARTED(false),
        ZONE_CHANGED(false),
    }

    sealed interface TrailOutcome {
        data object FirstRead : TrailOutcome
        data class Solved(val firstStart: Vec3, val target: Vec3?) : TrailOutcome
    }

    class CompassSolver {
        private enum class Phase { IDLE, READING_FIRST, WAITING_SECOND, READING_SECOND }

        private class Trail(val start: Vec3) {
            var direction: Vec3 = Vec3.ZERO
            var particles = 0
        }

        private var phase = Phase.IDLE
        private var first: Trail? = null
        private var second: Trail? = null
        private var lastParticle: Vec3 = Vec3.ZERO
        private var lastParticleAt = 0L

        fun use(eye: Vec3, now: Long): UseOutcome {
            val zone = Zone.of(eye)
            return when (phase) {
                Phase.IDLE -> {
                    if (zone == Zone.CRYSTAL_NUCLEUS) return UseOutcome.IN_NUCLEUS
                    startFirst(eye, now)
                    UseOutcome.FIRST_STARTED
                }
                Phase.WAITING_SECOND -> {
                    val start = requireNotNull(first).start
                    when {
                        start.distanceTo(eye) < MIN_DISTANCE_BETWEEN_USES -> UseOutcome.TOO_CLOSE
                        Zone.of(start) != zone -> {
                            reset()
                            if (zone == Zone.CRYSTAL_NUCLEUS) return UseOutcome.IN_NUCLEUS
                            startFirst(eye, now)
                            UseOutcome.ZONE_CHANGED
                        }
                        else -> {
                            second = Trail(eye)
                            follow(eye, now)
                            phase = Phase.READING_SECOND
                            UseOutcome.SECOND_STARTED
                        }
                    }
                }
                Phase.READING_FIRST, Phase.READING_SECOND -> {
                    if (now - lastParticleAt < PARTICLE_TIMEOUT_MS) return UseOutcome.STILL_READING
                    reset()
                    if (zone == Zone.CRYSTAL_NUCLEUS) return UseOutcome.IN_NUCLEUS
                    startFirst(eye, now)
                    UseOutcome.RESTARTED
                }
            }
        }

        fun particle(position: Vec3, now: Long): TrailOutcome? {
            val trail = when (phase) {
                Phase.READING_FIRST -> first
                Phase.READING_SECOND -> second
                else -> null
            } ?: return null
            if (position.distanceTo(lastParticle) > MAX_PARTICLE_GAP) return null
            follow(position, now)
            val heading = position.subtract(trail.start)
            if (heading.lengthSqr() < 1e-6) return null
            trail.direction = trail.direction.add(heading.normalize())
            trail.particles++
            if (trail.particles < PARTICLES_PER_TRAIL) return null
            if (phase == Phase.READING_FIRST) {
                phase = Phase.WAITING_SECOND
                return TrailOutcome.FirstRead
            }
            val firstTrail = requireNotNull(first)
            val target = intersect(firstTrail.start, firstTrail.direction.normalize(), trail.start, trail.direction.normalize())
            reset()
            return TrailOutcome.Solved(firstTrail.start, target)
        }

        fun reset() {
            phase = Phase.IDLE
            first = null
            second = null
            lastParticle = Vec3.ZERO
            lastParticleAt = 0
        }

        private fun startFirst(eye: Vec3, now: Long) {
            first = Trail(eye)
            second = null
            follow(eye, now)
            phase = Phase.READING_FIRST
        }

        private fun follow(position: Vec3, now: Long) {
            lastParticle = position
            lastParticleAt = now
        }
    }

    private const val PARTICLES_PER_TRAIL = 25
    private const val PARTICLE_TIMEOUT_MS = 500L
    private const val MAX_PARTICLE_GAP = 0.9
    private const val MIN_DISTANCE_BETWEEN_USES = 8.0

    private fun distanceSquared(a: Position, b: Position): Long {
        val dx = (a.x - b.x).toLong()
        val dy = (a.y - b.y).toLong()
        val dz = (a.z - b.z).toLong()
        return dx * dx + dy * dy + dz * dz
    }

    private fun normalize(text: String) = text.replace('’', '\'').lowercase().trim()

    private fun clean(raw: String) = stripFormatting(raw).trim()
}

internal class DeathSpotTracker {
    private val history = ArrayDeque<Position>()

    fun tick(position: Position) {
        history.addLast(position)
        while (history.size > HISTORY_TICKS) history.removeFirst()
    }

    fun deathSpot(): Position? {
        for (index in history.indices.reversed().drop(1)) {
            if (squaredDistance(history[index], history[index + 1]) > RESPAWN_JUMP * RESPAWN_JUMP) return history[index]
        }
        return history.lastOrNull()
    }

    fun clear() = history.clear()

    private fun squaredDistance(a: Position, b: Position): Long {
        val dx = (a.x - b.x).toLong()
        val dy = (a.y - b.y).toLong()
        val dz = (a.z - b.z).toLong()
        return dx * dx + dy * dy + dz * dz
    }

    companion object {
        const val MAX_SPOTS = 3
        private const val HISTORY_TICKS = 40
        private const val RESPAWN_JUMP = 64L

        fun isOwnDeath(raw: String): Boolean {
            val line = stripFormatting(raw).trim()
            return line.startsWith("☠ You ") || line.startsWith("You died")
        }
    }
}
