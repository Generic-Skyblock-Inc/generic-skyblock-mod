package dev.gsm.features.economy

import dev.gsm.core.data.PriceService.Snapshot
import dev.gsm.util.JsonFiles
import kotlinx.serialization.KSerializer
import net.fabricmc.loader.api.FabricLoader
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

internal class EconomyStore<T>(private val path: Path, private val serializer: KSerializer<T>, private val empty: T) {
    private val logger = LoggerFactory.getLogger(EconomyStore::class.java)

    fun load(): T = try {
        JsonFiles.readRecoverable(path) { content, _ -> JsonFiles.prettyJson.decodeFromString(serializer, content) } ?: empty
    } catch (error: IOException) {
        logger.warn("Could not read {}", path.fileName, error)
        empty
    } catch (error: IllegalArgumentException) {
        logger.warn("Ignoring unreadable {}", path.fileName, error)
        empty
    }

    fun save(value: T) {
        try {
            JsonFiles.writeAtomic(path, "gsm-economy-", JsonFiles.prettyJson.encodeToString(serializer, value))
        } catch (error: IOException) {
            logger.warn("Could not save {}", path.fileName, error)
        }
    }

    companion object {
        fun configFile(name: String): Path = FabricLoader.getInstance().configDir.resolve("gsm").resolve(name)
    }
}

internal object EconomyPrices {
    fun buyCost(snapshot: Snapshot, id: String): Double? =
        snapshot.bazaar[id]?.buyPrice?.takeIf { it > 0.0 && it.isFinite() } ?: snapshot.lowestBinQuote(id)

    fun sellValue(snapshot: Snapshot, id: String, npcPrice: Double?): Double? =
        listOfNotNull(snapshot.bazaarSellQuote(id), snapshot.lowestBinQuote(id), npcPrice?.takeIf { it > 0.0 && it.isFinite() })
            .maxOrNull()
}
