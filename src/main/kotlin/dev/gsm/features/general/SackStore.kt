package dev.gsm.features.general

import dev.gsm.core.config.GsmPaths
import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import java.io.IOException
import java.nio.file.Path
import java.util.UUID

@Serializable
internal data class SackItem(val amount: Long, val id: String? = null) {
    init {
        require(amount >= 0) { "Negative sack amount" }
        require(id == null || id.isNotBlank()) { "Blank sack item id" }
    }
}

internal class SackStore(private val path: Path) {
    constructor(paths: GsmPaths, uuid: UUID, profile: String) :
        this(paths.profileFile(uuid.toString(), profile, "sacks", "sacks"))

    private var writable = true

    fun load(): Map<String, SackItem> {
        writable = false
        val items = JsonFiles.readRecoverable(path) { content, _ ->
            val stored = JsonFiles.prettyJson.decodeFromString<Map<String, SackItem>>(content)
            require(stored.keys.none(String::isBlank)) { "Blank sack item name" }
            stored
        }.orEmpty()
        writable = true
        return items
    }

    fun save(items: Map<String, SackItem>) {
        if (!writable) throw IOException("reload sacks before saving")
        val content = if (items.isEmpty()) null else JsonFiles.prettyJson.encodeToString<Map<String, SackItem>>(items.toSortedMap())
        JsonFiles.writeOrDelete(path, "gsm-sacks-", content)
    }
}
