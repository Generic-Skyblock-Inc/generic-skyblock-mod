package dev.gsm.features.inventory.crafthelper

import dev.gsm.util.JsonFiles
import kotlinx.serialization.Serializable
import java.io.IOException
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

internal class CraftHelperStore(resolvePath: () -> Path) {
    constructor(path: Path) : this({ path })

    private val path by lazy(resolvePath)
    private var loadFailure: Exception? = null
    var tracked: TrackedCraft? = null
        private set

    fun load() {
        try {
            tracked = JsonFiles.readRecoverable(path) { content, _ ->
                JsonFiles.prettyJson.decodeFromString<TrackedCraft?>(content)
            }
            loadFailure = null
        } catch (error: Exception) {
            loadFailure = error
            throw error
        }
    }

    fun save(next: TrackedCraft?) {
        loadFailure?.let { error ->
            if (next == null || error !is IllegalArgumentException) throw IOException("reload tracked craft before saving", error)
        }
        val content = next?.let { JsonFiles.prettyJson.encodeToString(it) }
        JsonFiles.writeOrDelete(path, "gsm-craft-helper-", content)
        loadFailure = null
        tracked = next
    }
}
