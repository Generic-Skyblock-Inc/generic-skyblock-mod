package dev.gsm.features.render

import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

@Serializable
internal data class SavedWaypoint(
    val x: Int,
    val y: Int,
    val z: Int,
    val name: String? = null,
    val enabled: Boolean = true,
    val color: Int? = null,
    val showLabel: Boolean = true,
    val radius: Int = 0,
) {
    val position: WaypointParser.Position get() = WaypointParser.Position(x, y, z)

    companion object {
        const val MAX_RADIUS = 100
    }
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
    val shownWaypoints: List<IndexedValue<SavedWaypoint>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        waypoints.withIndex().filter { it.value.enabled }
    }

    fun colorOf(point: SavedWaypoint): Int = point.color ?: color

    fun withEveryPoint(enabled: Boolean): WaypointGroup = copy(waypoints = waypoints.map { it.copy(enabled = enabled) })

    fun withPoint(point: SavedWaypoint): WaypointGroup {
        require(waypoints.size < MAX_WAYPOINTS) { "group is full" }
        return copy(waypoints = waypoints + point)
    }

    fun withPoint(index: Int, point: SavedWaypoint): WaypointGroup =
        copy(waypoints = waypoints.mapIndexed { at, existing -> if (at == index) point else existing })

    fun withoutPoint(index: Int): WaypointGroup = copy(waypoints = waypoints.filterIndexed { at, _ -> at != index })

    fun withPointMoved(from: Int, to: Int): WaypointGroup {
        if (from !in waypoints.indices || to !in waypoints.indices || from == to) return this
        return copy(waypoints = waypoints.toMutableList().apply { add(to, removeAt(from)) })
    }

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

    fun create(island: String, name: String): WaypointGroup {
        val base = requireNotNull(WaypointGroup.cleanName(name)) { "group name is empty" }
        return WaypointGroup(freeName(island, base), island).also { groups = groups + it }
    }

    fun addPoint(island: String, name: String, point: SavedWaypoint): WaypointGroup {
        val cleanName = requireNotNull(WaypointGroup.cleanName(name)) { "group name is empty" }
        val existing = find(island, cleanName)
        if (existing == null) {
            val created = WaypointGroup(cleanName, island, waypoints = listOf(point))
            groups = groups + created
            return created
        }
        val index = existing.waypoints.indexOfFirst { it.position == point.position }
        val saved = existing.waypoints.getOrNull(index)
        val updated = if (saved == null) existing.withPoint(point) else existing.withPoint(index, saved.copy(name = point.name ?: saved.name))
        replace(existing, updated)
        return updated
    }

    fun change(island: String, name: String, change: (WaypointGroup) -> WaypointGroup): WaypointGroup? {
        val existing = find(island, name) ?: return null
        val updated = change(existing).copy(name = existing.name, island = existing.island)
        replace(existing, updated)
        return updated
    }

    fun rename(island: String, name: String, newName: String): WaypointGroup? {
        val existing = find(island, name) ?: return null
        val clean = requireNotNull(WaypointGroup.cleanName(newName)) { "group needs a name" }
        val taken = find(island, clean)
        require(taken == null || taken === existing) { "there is already a group named $clean here" }
        val updated = existing.copy(name = clean)
        replace(existing, updated)
        return updated
    }

    fun setEnabled(island: String, name: String, enabled: Boolean): WaypointGroup? =
        change(island, name) { it.copy(enabled = enabled) }

    fun setOrdered(island: String, name: String, ordered: Boolean): WaypointGroup? =
        change(island, name) { it.copy(ordered = ordered) }

    fun remove(island: String, name: String): WaypointGroup? {
        val existing = find(island, name) ?: return null
        groups = groups - existing
        return existing
    }

    fun restore(saved: List<WaypointGroup>) {
        groups = saved.toList()
    }

    fun import(imported: List<WaypointGroup>): List<WaypointGroup> = imported.filter { it.waypoints.isNotEmpty() }.map { group ->
        val name = freeName(group.island, WaypointGroup.cleanName(group.name) ?: "imported")
        group.copy(name = name, waypoints = group.waypoints.take(WaypointGroup.MAX_WAYPOINTS)).also { groups = groups + it }
    }

    private fun freeName(island: String, base: String): String = generateSequence(1) { it + 1 }
        .map { if (it == 1) base else "$base $it" }
        .first { find(island, it) == null }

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

internal class WaypointLibrary(private val store: WaypointGroupStore, private val changed: () -> Unit = {}) {
    @Volatile
    private var book: WaypointGroupBook? = null
    private var unreadable = false

    val groups: List<WaypointGroup> get() = loaded()?.groups.orEmpty()

    fun on(island: String): List<WaypointGroup> = loaded()?.on(island).orEmpty()

    fun reload() {
        book = null
        unreadable = false
        changed()
    }

    fun <T> edit(change: (WaypointGroupBook) -> T): T {
        val current = loaded() ?: throw IllegalStateException("saved waypoints couldnt be read")
        val updated = WaypointGroupBook(current.groups)
        val result = change(updated)
        if (updated.groups == current.groups) return result
        try {
            store.save(updated.groups)
        } catch (error: Exception) {
            if (error !is IOException && error !is SecurityException) throw error
            logger.warn("Could not save waypoint groups", error)
            throw IllegalStateException("couldnt save waypoints", error)
        }
        book = updated
        changed()
        return result
    }

    fun import(text: String, defaultIsland: String?): List<WaypointGroup> {
        val imported = WaypointFormats.decode(text, defaultIsland)
        return edit { it.import(imported.groups) }
    }

    private fun loaded(): WaypointGroupBook? {
        book?.let { return it }
        if (unreadable) return null
        val loaded = try {
            WaypointGroupBook(store.load())
        } catch (error: IOException) {
            logger.warn("Could not read waypoint groups", error)
            unreadable = true
            return null
        } catch (error: IllegalArgumentException) {
            logger.warn("Waypoint groups were corrupt, starting fresh", error)
            WaypointGroupBook()
        }
        book = loaded
        return loaded
    }

    companion object {
        private val logger = LoggerFactory.getLogger(WaypointLibrary::class.java)

        fun importSummary(imported: List<WaypointGroup>): String {
            val count = imported.sumOf { it.waypoints.size }
            val waypoints = if (count == 1) "1 waypoint" else "$count waypoints"
            val groups = if (imported.size == 1) imported.single().name else "${imported.size} groups"
            val islands = imported.map { IslandModes.displayName(it.island) }.distinct().joinToString()
            return "imported $waypoints into $groups, shown on $islands"
        }
    }
}
