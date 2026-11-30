package dev.gsm.features.slayers

import dev.gsm.util.JsonFiles
import java.nio.file.Path

internal class SlayerCarryStore(private val path: Path) {
    fun load(): List<CarryClient> = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<List<CarryClient>>(content)
    }.orEmpty().filter { it.name.isNotBlank() && it.requested > 0 }

    fun save(clients: List<CarryClient>) {
        JsonFiles.writeAtomic(path, "gsm-slayer-carries-", JsonFiles.prettyJson.encodeToString<List<CarryClient>>(clients))
    }
}
