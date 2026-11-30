package dev.gsm.features.dungeons

import dev.gsm.util.JsonFiles
import java.io.IOException
import java.nio.file.Path

internal class DungeonWaypointStore(resolvePath: () -> Path) {
    constructor(path: Path) : this({ path })

    private val path by lazy(resolvePath)

    var pack = DungeonWaypointPack()
        private set
    var readable = false
        private set

    fun invalidate() {
        pack = DungeonWaypointPack()
        readable = false
    }

    fun load(): Exception? {
        if (readable) return null
        val stored = try {
            JsonFiles.readRecoverable(path) { content, _ -> DungeonWaypointCodec.decodeJson(content) }
        } catch (unreadable: IOException) {
            return unreadable
        } catch (corrupt: IllegalArgumentException) {
            readable = true
            return corrupt
        }
        if (stored != null) pack = stored
        readable = true
        return null
    }

    fun update(change: (DungeonWaypointPack) -> DungeonWaypointPack): Boolean {
        if (!readable) return false
        val changed = change(pack)
        val content = changed.takeIf { it.size != 0 }?.let { DungeonWaypointCodec.encodeJson(it, prettyPrint = true) }
        JsonFiles.writeOrDelete(path, "gsm-dungeon-waypoints-", content)
        pack = changed
        return true
    }
}
