package dev.gsm.features.general.itemlist

import dev.gsm.util.JsonFiles
import java.nio.file.Path

internal class ItemFavouritesStore(private val path: Path) {
    var favourites: Set<String> = emptySet()
        private set

    fun load() {
        favourites = JsonFiles.readRecoverable(path) { content, _ ->
            JsonFiles.prettyJson.decodeFromString<Set<String>>(content).filterTo(LinkedHashSet(), String::isNotBlank)
        }.orEmpty()
    }

    fun toggle(id: String): Boolean {
        require(id.isNotBlank())
        val next = if (id in favourites) favourites - id else favourites + id
        JsonFiles.writeAtomic(path, "gsm-item-favourites-", JsonFiles.prettyJson.encodeToString(next.sorted()))
        favourites = next
        return id in favourites
    }
}
