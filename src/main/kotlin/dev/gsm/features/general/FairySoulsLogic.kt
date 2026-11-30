package dev.gsm.features.general

import dev.gsm.core.config.GsmPaths
import dev.gsm.core.repo.NeuCoordinate
import dev.gsm.util.JsonFiles
import dev.gsm.util.stripFormatting
import java.nio.file.Path
import java.util.UUID

internal object FairySoulsLogic {
    const val REACH = 5.0
    private val collectMessages = setOf("SOUL! You found a Fairy Soul!", "You have already found that Fairy Soul!")

    fun isCollect(message: String): Boolean = stripFormatting(message).trim() in collectMessages

    fun nearest(souls: Collection<NeuCoordinate>, x: Double, y: Double, z: Double, radius: Double = REACH): NeuCoordinate? =
        souls.asSequence()
            .map { it to distanceSquared(it, x, y, z) }
            .filter { (_, distance) -> distance <= radius * radius }
            .minByOrNull { (_, distance) -> distance }
            ?.first

    private fun distanceSquared(soul: NeuCoordinate, x: Double, y: Double, z: Double): Double {
        val dx = soul.x + 0.5 - x
        val dy = soul.y + 0.5 - y
        val dz = soul.z + 0.5 - z
        return dx * dx + dy * dy + dz * dz
    }
}

internal class FairySoulBook(saved: Map<String, Set<NeuCoordinate>> = emptyMap()) {
    private val found = saved.mapValuesTo(HashMap()) { (_, souls) -> souls.toMutableSet() }

    fun isFound(island: String, soul: NeuCoordinate): Boolean = found[island]?.contains(soul) == true

    fun missing(island: String, souls: List<NeuCoordinate>): List<NeuCoordinate> = souls.filterNot { isFound(island, it) }

    fun mark(island: String, soul: NeuCoordinate, asFound: Boolean): Boolean =
        if (asFound) found.getOrPut(island, ::HashSet).add(soul) else found[island]?.remove(soul) == true

    fun markAll(island: String, souls: List<NeuCoordinate>, asFound: Boolean): Boolean =
        souls.map { mark(island, it, asFound) }.any { it }

    fun snapshot(): Map<String, Set<NeuCoordinate>> = found.filterValues { it.isNotEmpty() }.mapValues { (_, souls) -> souls.toSet() }
}

internal class FairySoulStore(private val path: Path) {
    constructor(paths: GsmPaths, uuid: UUID, profile: String) :
        this(paths.profileFile(uuid.toString(), profile, "fairy-souls", "fairy-souls"))

    fun load(): Map<String, Set<NeuCoordinate>> = JsonFiles.readRecoverable(path) { content, markCorrupt ->
        JsonFiles.prettyJson.decodeFromString<Map<String, List<List<Int>>>>(content).mapValues { (_, souls) ->
            souls.mapNotNull { coordinates ->
                if (coordinates.size == 3) NeuCoordinate(coordinates[0], coordinates[1], coordinates[2]) else null.also { markCorrupt() }
            }.toSet()
        }
    }.orEmpty()

    fun save(found: Map<String, Set<NeuCoordinate>>) {
        val sorted = found.filterValues { it.isNotEmpty() }.toSortedMap().mapValues { (_, souls) ->
            souls.sortedWith(compareBy(NeuCoordinate::x, NeuCoordinate::y, NeuCoordinate::z)).map { listOf(it.x, it.y, it.z) }
        }
        val content = sorted.takeIf { it.isNotEmpty() }?.let { JsonFiles.prettyJson.encodeToString(it) }
        JsonFiles.writeOrDelete(path, "gsm-fairy-souls-", content)
    }
}
