package dev.gsm.features.general

import dev.gsm.util.JsonFiles
import java.nio.file.Path

internal class ItemProtectionStore(private val path: Path) {
    private var protected = emptySet<String>()
    val isEmpty: Boolean get() = protected.isEmpty()

    fun load() {
        protected = JsonFiles.readRecoverable(path) { content, _ ->
            val uuids = JsonFiles.prettyJson.decodeFromString<Set<String>>(content)
            require(uuids.all(::validUuid)) { "Invalid item uuid" }
            uuids
        }.orEmpty()
    }

    fun toggle(uuid: String): Boolean {
        require(validUuid(uuid))
        val next = if (uuid in protected) protected - uuid else protected + uuid
        JsonFiles.writeAtomic(path, "gsm-item-protection-", JsonFiles.prettyJson.encodeToString(next.sorted()))
        protected = next
        return uuid in protected
    }

    fun protects(uuid: String?): Boolean = uuid != null && uuid in protected

    companion object {
        fun validUuid(uuid: String): Boolean = uuid.isNotBlank() && uuid.length <= 64 && uuid.none(Char::isWhitespace)
    }
}
