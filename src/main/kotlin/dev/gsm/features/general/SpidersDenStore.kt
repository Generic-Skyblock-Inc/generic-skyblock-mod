package dev.gsm.features.general

import dev.gsm.util.JsonFiles
import java.nio.file.Path

internal class FoundRelicsFile(private val path: Path) {
    fun load(): Map<String, Set<RelicSpot>> = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<Map<String, Set<RelicSpot>>>(content)
    }.orEmpty()

    fun save(found: Map<String, Set<RelicSpot>>) {
        val sorted = found.filterValues { it.isNotEmpty() }.toSortedMap().mapValues { (_, spots) ->
            spots.sortedWith(compareBy(RelicSpot::x, RelicSpot::y, RelicSpot::z)).toSet()
        }
        val content = sorted.takeIf { it.isNotEmpty() }?.let { JsonFiles.prettyJson.encodeToString(it) }
        JsonFiles.writeOrDelete(path, "gsm-spiders-den-relics-", content)
    }
}

internal class FoundRelics(stored: Map<String, Set<RelicSpot>>) {
    private val byProfile = stored.mapValuesTo(mutableMapOf()) { (_, spots) -> spots.toMutableSet() }
    private val pending = mutableSetOf<RelicSpot>()

    val all: Map<String, Set<RelicSpot>> get() = byProfile

    fun found(profile: String?): Set<RelicSpot> = profile?.let { byProfile[it].orEmpty() + pending } ?: pending

    fun mark(profile: String?, spots: Collection<RelicSpot>): Boolean {
        if (profile == null) {
            pending += spots
            return false
        }
        return byProfile.getOrPut(profile) { mutableSetOf() }.addAll(spots)
    }

    fun adopt(profile: String): Boolean {
        if (pending.isEmpty()) return false
        val changed = byProfile.getOrPut(profile) { mutableSetOf() }.addAll(pending)
        pending.clear()
        return changed
    }

    fun reset(profile: String?): Boolean {
        pending.clear()
        return profile != null && byProfile.remove(profile) != null
    }
}
