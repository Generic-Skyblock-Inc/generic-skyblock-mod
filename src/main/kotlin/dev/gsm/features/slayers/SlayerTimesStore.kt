package dev.gsm.features.slayers

import dev.gsm.util.JsonFiles
import java.nio.file.Path

internal class SlayerTimesStore(private val path: Path) {
    fun load(): Map<String, Map<String, Long>> = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<Map<String, Map<String, Long>>>(content)
    }.orEmpty().mapValues { (_, times) -> times.filterValues { it > 0 } }

    fun save(bests: Map<String, Map<String, Long>>) {
        val sorted = bests.mapValues { (_, times) -> times.toSortedMap() }.toSortedMap()
        JsonFiles.writeAtomic(path, "gsm-slayer-times-", JsonFiles.prettyJson.encodeToString<Map<String, Map<String, Long>>>(sorted))
    }
}
