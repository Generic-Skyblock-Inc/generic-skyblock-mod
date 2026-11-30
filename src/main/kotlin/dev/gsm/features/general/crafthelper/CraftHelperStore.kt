package dev.gsm.features.general.crafthelper

import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import java.nio.file.Path

@Serializable
internal data class TrackedCraft(val itemId: String, val amount: Long) {
    init {
        require(itemId.isNotBlank()) { "Blank tracked item id" }
        require(amount in 1..MAX_AMOUNT) { "Tracked amount out of range" }
    }

    companion object {
        const val MAX_AMOUNT = 1_000_000L
    }
}

internal class CraftHelperStore(private val path: Path) {
    var tracked: TrackedCraft? = null
        private set

    fun load() {
        tracked = JsonFiles.readRecoverable(path) { content, _ ->
            JsonFiles.prettyJson.decodeFromString<TrackedCraft?>(content)
        }
    }

    fun save(next: TrackedCraft?) {
        JsonFiles.writeAtomic(path, "gsm-craft-helper-", JsonFiles.prettyJson.encodeToString<TrackedCraft?>(next))
        tracked = next
    }
}
