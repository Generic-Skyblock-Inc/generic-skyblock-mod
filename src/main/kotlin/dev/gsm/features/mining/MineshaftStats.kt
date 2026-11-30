package dev.gsm.features.mining

import dev.gsm.core.config.GsmPaths
import dev.gsm.features.mining.MineshaftLogic.ShaftType
import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import java.io.IOException
import java.nio.file.Path
import java.util.EnumMap
import java.util.UUID

@Serializable
internal data class StoredShaftStats(
    val entered: Map<String, Int> = emptyMap(),
    val sinceVanguard: Int = 0,
    val lastInstance: String? = null,
    val since: Map<String, Int>? = null,
) {
    init {
        require(entered.values.all { it >= 0 }) { "Negative shaft count" }
        require(sinceVanguard >= 0) { "Negative shafts since Vanguard" }
        require(since.orEmpty().values.all { it >= 0 }) { "Negative shafts since a type" }
    }
}

internal class ShaftStats {
    private val entered = EnumMap<ShaftType, Int>(ShaftType::class.java)
    private val since = EnumMap<ShaftType, Int>(ShaftType::class.java)

    val sinceVanguard: Int get() = since(ShaftType.VANGUARD) ?: total
    var lastInstance: String? = null
        private set

    val total: Int get() = entered.values.sum()

    val isEmpty: Boolean get() = entered.isEmpty() && since.values.all { it == 0 } && lastInstance == null

    fun entered(type: ShaftType): Int = entered[type] ?: 0

    fun since(type: ShaftType): Int? = since[type] ?: total.takeIf { entered(type) == 0 }

    fun record(type: ShaftType, instance: String?): Boolean {
        if (instance != null && instance == lastInstance) return false
        lastInstance = instance
        for (other in ShaftType.entries) {
            since(other)?.let { since[other] = it + 1 }
        }
        entered[type] = entered(type) + 1
        since[type] = 0
        return true
    }

    fun clear() {
        entered.clear()
        since.clear()
        lastInstance = null
    }

    fun encode(): StoredShaftStats = StoredShaftStats(
        entered.entries.associate { (type, count) -> type.name to count }.toSortedMap(),
        sinceVanguard,
        lastInstance,
        since.entries.associate { (type, count) -> type.name to count }.toSortedMap(),
    )

    fun restore(stored: StoredShaftStats) {
        clear()
        for ((name, count) in stored.entered) {
            val type = ShaftType.entries.firstOrNull { it.name == name } ?: continue
            if (count > 0) entered[type] = count
        }
        for ((name, count) in stored.since.orEmpty()) {
            val type = ShaftType.entries.firstOrNull { it.name == name } ?: continue
            since[type] = count
        }
        if (stored.since == null || ShaftType.VANGUARD.name !in stored.since) since[ShaftType.VANGUARD] = stored.sinceVanguard
        lastInstance = stored.lastInstance
    }
}

internal class ShaftStatsStore(path: () -> Path) {
    constructor(path: Path) : this({ path })
    constructor(paths: GsmPaths, uuid: UUID, profile: String) :
        this({ paths.profileFile(uuid.toString(), profile, "mineshaft", "mineshaft") })

    private val file by lazy(path)
    val stats = ShaftStats()
    var readable = false
        private set

    fun load(): Exception? {
        if (readable) return null
        val stored = try {
            JsonFiles.readRecoverable(file) { content, _ -> JsonFiles.prettyJson.decodeFromString<StoredShaftStats>(content) }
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
        val content = if (stats.isEmpty) null else JsonFiles.prettyJson.encodeToString(stats.encode())
        JsonFiles.writeOrDelete(file, "gsm-mineshaft-stats-", content)
        return true
    }
}
