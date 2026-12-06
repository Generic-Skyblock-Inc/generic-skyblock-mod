package dev.gsm.features.dungeons

import dev.gsm.util.JsonFiles
import java.io.IOException
import java.nio.file.Path

internal class DungeonWaypointStore(resolvePath: () -> Path) {
    constructor(path: Path) : this({ path })

    private val path by lazy(resolvePath)
    private val undoHistory = ArrayDeque<DungeonWaypointPack>()

    var library = DungeonWaypointLibrary()
        private set
    val pack: DungeonWaypointPack get() = library.activePack
    val activePackName: String get() = library.active
    val packNames: List<String> get() = library.packs.keys.sorted()
    var readable = false
        private set

    fun invalidate() {
        library = DungeonWaypointLibrary()
        undoHistory.clear()
        readable = false
    }

    fun load(): Exception? {
        if (readable) return null
        val stored = try {
            JsonFiles.readRecoverable(path) { content, _ -> DungeonWaypointCodec.decodeLibraryJson(content) }
        } catch (unreadable: IOException) {
            return unreadable
        } catch (corrupt: IllegalArgumentException) {
            readable = true
            return corrupt
        }
        if (stored != null) library = stored
        readable = true
        return null
    }

    fun update(change: (DungeonWaypointPack) -> DungeonWaypointPack): Boolean {
        if (!readable) return false
        val previous = pack
        val changed = change(previous)
        if (changed != previous) {
            undoHistory.addLast(previous)
            while (undoHistory.size > MAX_UNDO) undoHistory.removeFirst()
        }
        return saveLibrary(library.withActivePack(changed))
    }

    fun undo(): Boolean {
        if (!readable || undoHistory.isEmpty()) return false
        val previous = undoHistory.removeLast()
        return saveLibrary(library.withActivePack(previous))
    }

    fun selectPack(name: String): Boolean {
        if (!readable) return false
        val next = library.select(name) ?: return false
        undoHistory.clear()
        return saveLibrary(next)
    }

    fun createPack(name: String): Boolean {
        if (!readable) return false
        val next = library.create(name) ?: return false
        undoHistory.clear()
        return saveLibrary(next)
    }

    fun deletePack(name: String): Boolean {
        if (!readable) return false
        val next = library.delete(name) ?: return false
        undoHistory.clear()
        return saveLibrary(next)
    }

    private fun saveLibrary(next: DungeonWaypointLibrary): Boolean {
        val content = next.takeUnless { it.isEmpty() }?.let { DungeonWaypointCodec.encodeLibraryJson(it, prettyPrint = true) }
        JsonFiles.writeOrDelete(path, "gsm-dungeon-waypoints-", content)
        library = next
        return true
    }

    private companion object {
        const val MAX_UNDO = 20
    }
}
