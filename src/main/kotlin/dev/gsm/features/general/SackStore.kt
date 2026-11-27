package dev.gsm.features.general

import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import java.nio.file.Path

@Serializable
internal data class SackItem(val amount: Long, val id: String? = null) {
    init {
        require(amount >= 0) { "Negative sack amount" }
        require(id == null || id.isNotBlank()) { "Blank sack item id" }
    }
}

internal class SackStore(private val path: Path) {
    fun load(): Map<String, SackItem> = JsonFiles.readRecoverable(path) { content, _ ->
        val items = JsonFiles.prettyJson.decodeFromString<Map<String, SackItem>>(content)
        require(items.keys.none(String::isBlank)) { "Blank sack item name" }
        items
    }.orEmpty()

    fun save(items: Map<String, SackItem>) {
        JsonFiles.writeAtomic(path, "gsm-sacks-", JsonFiles.prettyJson.encodeToString<Map<String, SackItem>>(items.toSortedMap()))
    }
}
