package dev.gsm.features.render

import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import java.nio.file.Path

@Serializable
internal data class SavedWaypoint(val x: Int, val y: Int, val z: Int, val name: String? = null) {
    val position: WaypointParser.Position get() = WaypointParser.Position(x, y, z)
}

@Serializable
internal data class WaypointGroup(
    val name: String,
    val island: String,
    val enabled: Boolean = true,
    val color: Int = DEFAULT_COLOR,
    val waypoints: List<SavedWaypoint> = emptyList(),
    val ordered: Boolean = false,
) {
    companion object {
        const val DEFAULT_COLOR = 0xFF55FF55.toInt()
        const val MAX_NAME_LENGTH = 32
        const val MAX_WAYPOINTS = 2_000

        fun cleanName(raw: String): String? = WaypointParser.cleanLabel(raw)?.take(MAX_NAME_LENGTH)?.trim()?.ifBlank { null }
    }
}

@Serializable
internal data class WaypointGroupFile(val groups: List<WaypointGroup> = emptyList())

internal class WaypointGroupBook(groups: List<WaypointGroup> = emptyList()) {
    var groups: List<WaypointGroup> = groups.toList()
        private set

    fun on(island: String): List<WaypointGroup> = groups.filter { it.island == island }

    fun find(island: String, name: String): WaypointGroup? = groups.firstOrNull { it.island == island && it.name.equals(name.trim(), true) }

    fun addPoint(island: String, name: String, point: SavedWaypoint): WaypointGroup {
        val cleanName = requireNotNull(WaypointGroup.cleanName(name)) { "group name is empty" }
        val existing = find(island, cleanName)
        if (existing == null) {
            val created = WaypointGroup(cleanName, island, waypoints = listOf(point))
            groups = groups + created
            return created
        }
        require(existing.waypoints.size < WaypointGroup.MAX_WAYPOINTS) { "group is full" }
        val updated = existing.copy(waypoints = existing.waypoints.filterNot { it.position == point.position } + point)
        replace(existing, updated)
        return updated
    }

    fun setEnabled(island: String, name: String, enabled: Boolean): WaypointGroup? {
        val existing = find(island, name) ?: return null
        val updated = existing.copy(enabled = enabled)
        replace(existing, updated)
        return updated
    }

    fun setOrdered(island: String, name: String, ordered: Boolean): WaypointGroup? {
        val existing = find(island, name) ?: return null
        val updated = existing.copy(ordered = ordered)
        replace(existing, updated)
        return updated
    }

    fun remove(island: String, name: String): WaypointGroup? {
        val existing = find(island, name) ?: return null
        groups = groups - existing
        return existing
    }

    fun import(imported: List<WaypointGroup>): List<WaypointGroup> = imported.filter { it.waypoints.isNotEmpty() }.map { group ->
        val base = WaypointGroup.cleanName(group.name) ?: "imported"
        val name = generateSequence(1) { it + 1 }
            .map { if (it == 1) base else "$base $it" }
            .first { find(group.island, it) == null }
        group.copy(name = name, waypoints = group.waypoints.take(WaypointGroup.MAX_WAYPOINTS)).also { groups = groups + it }
    }

    private fun replace(old: WaypointGroup, new: WaypointGroup) {
        groups = groups.map { if (it === old) new else it }
    }
}

internal class WaypointGroupStore(private val path: Path) {
    fun load(): List<WaypointGroup> = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<WaypointGroupFile>(content).groups
    }.orEmpty()

    fun save(groups: List<WaypointGroup>) {
        val content = groups.takeIf { it.isNotEmpty() }?.let { JsonFiles.prettyJson.encodeToString(WaypointGroupFile(it)) }
        JsonFiles.writeOrDelete(path, "gsm-waypoints-", content)
    }
}
