package dev.gsm.features.mining

import dev.gsm.features.mining.MineshaftLogic.ShaftType
import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import java.io.IOException
import java.nio.file.Path
import java.util.EnumMap

@Serializable
internal data class StoredShaftStats(
    val entered: Map<String, Int> = emptyMap(),
    val sinceVanguard: Int = 0,
    val lastInstance: String? = null,
) {
    init {
        require(entered.values.all { it >= 0 }) { "Negative shaft count" }
        require(sinceVanguard >= 0) { "Negative shafts since Vanguard" }
    }
}

internal class ShaftStats {
    private val entered = EnumMap<ShaftType, Int>(ShaftType::class.java)

    var sinceVanguard = 0
        private set
    var lastInstance: String? = null
        private set

    val total: Int get() = entered.values.sum()

    fun entered(type: ShaftType): Int = entered[type] ?: 0

    fun record(type: ShaftType, instance: String?): Boolean {
        if (instance != null && instance == lastInstance) return false
        lastInstance = instance
        entered[type] = entered(type) + 1
        sinceVanguard = if (type == ShaftType.VANGUARD) 0 else sinceVanguard + 1
        return true
    }

    fun clear() {
        entered.clear()
        sinceVanguard = 0
        lastInstance = null
    }

    fun encode(): StoredShaftStats =
        StoredShaftStats(entered.entries.associate { (type, count) -> type.name to count }.toSortedMap(), sinceVanguard, lastInstance)

    fun restore(stored: StoredShaftStats) {
        clear()
        for ((name, count) in stored.entered) {
            val type = ShaftType.entries.firstOrNull { it.name == name } ?: continue
            if (count > 0) entered[type] = count
        }
        sinceVanguard = stored.sinceVanguard
        lastInstance = stored.lastInstance
    }
}

internal class ShaftStatsStore(private val path: Path) {
    val stats = ShaftStats()
    var readable = false
        private set

    fun load(): Exception? {
        if (readable) return null
        val stored = try {
            JsonFiles.readRecoverable(path) { content, _ -> JsonFiles.prettyJson.decodeFromString<StoredShaftStats>(content) }
        } catch (unreadable: IOException) {
            return unreadable
        } catch (corrupt: IllegalArgumentException) {
            stats.clear()
            readable = true
            return corrupt
        }
        stats.restore(stored ?: StoredShaftStats())
        readable = true
        return null
    }

    fun save(): Boolean {
        if (!readable) return false
        JsonFiles.writeAtomic(path, "gsm-mineshaft-stats-", JsonFiles.prettyJson.encodeToString(stats.encode()))
        return true
    }
}
