package dev.gsm.features.general

import dev.gsm.util.JsonFiles
import java.io.IOException
import java.nio.file.Path

internal class ItemProtectionStore(private val path: Path) {
    private var protected = emptySet<String>()
    private var writable = true
    val isEmpty: Boolean get() = protected.isEmpty()

    fun load() {
        writable = false
        protected = JsonFiles.readRecoverable(path) { content, _ ->
            val uuids = JsonFiles.prettyJson.decodeFromString<Set<String>>(content)
            require(uuids.all(::validUuid)) { "Invalid item uuid" }
            uuids
        }.orEmpty()
        writable = true
    }

    fun toggle(uuid: String): Boolean {
        require(validUuid(uuid))
        if (!writable) throw IOException("reload protected items before saving")
        val next = if (uuid in protected) protected - uuid else protected + uuid
        val content = if (next.isEmpty()) null else JsonFiles.prettyJson.encodeToString(next.sorted())
        JsonFiles.writeOrDelete(path, "gsm-item-protection-", content)
        protected = next
        return uuid in protected
    }

    fun protects(uuid: String?): Boolean = uuid != null && uuid in protected

    companion object {
        fun validUuid(uuid: String): Boolean = uuid.isNotBlank() && uuid.length <= 64 && uuid.none(Char::isWhitespace)
    }
}
