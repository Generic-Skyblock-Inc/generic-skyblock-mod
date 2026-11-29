package dev.gsm.features.slayers

import dev.gsm.features.slayers.SlayerProfitLogic.Tally
import dev.gsm.util.JsonFiles
import java.nio.file.Path

internal class SlayerProfitStore(private val path: Path) {
    fun load(): Map<String, Tally> = JsonFiles.readRecoverable(path) { content, _ ->
        JsonFiles.prettyJson.decodeFromString<Map<String, Tally>>(content)
    }.orEmpty()

    fun save(tallies: Map<String, Tally>) {
        JsonFiles.writeAtomic(path, "gsm-slayer-profit-", JsonFiles.prettyJson.encodeToString<Map<String, Tally>>(tallies.toSortedMap()))
    }
}
