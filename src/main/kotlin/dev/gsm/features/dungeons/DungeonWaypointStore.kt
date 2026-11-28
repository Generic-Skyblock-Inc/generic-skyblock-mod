package dev.gsm.features.dungeons

import dev.gsm.util.JsonFiles
import java.io.IOException
import java.nio.file.Path

internal class DungeonWaypointStore(private val path: Path) {
    var pack = DungeonWaypointPack()
        private set
    var readable = false
        private set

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
        JsonFiles.writeAtomic(path, "gsm-dungeon-waypoints-", DungeonWaypointCodec.encodeJson(changed, prettyPrint = true))
        pack = changed
        return true
    }
}
