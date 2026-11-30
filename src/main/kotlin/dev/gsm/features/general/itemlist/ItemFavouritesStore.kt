package dev.gsm.features.general.itemlist

import dev.gsm.util.JsonFiles
import java.nio.file.Path

internal class ItemFavouritesStore(resolvePath: () -> Path) {
    constructor(path: Path) : this({ path })

    private val path by lazy(resolvePath)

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
        val content = next.takeIf { it.isNotEmpty() }?.let { JsonFiles.prettyJson.encodeToString(it.sorted()) }
        JsonFiles.writeOrDelete(path, "gsm-item-favourites-", content)
        favourites = next
        return id in favourites
    }
}
