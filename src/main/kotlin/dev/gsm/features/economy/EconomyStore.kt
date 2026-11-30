package dev.gsm.features.economy

import dev.gsm.core.data.PriceService.Snapshot
import dev.gsm.util.JsonStore
import kotlinx.serialization.KSerializer
import net.fabricmc.loader.api.FabricLoader
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

internal class EconomyStore<T : Any>(private val path: Path, serializer: KSerializer<T>, private val empty: T) :
    JsonStore<T>(path, "gsm-economy-", serializer, empty) {
    private val logger = LoggerFactory.getLogger(EconomyStore::class.java)

    override fun load(): T = try {
        super.load()
    } catch (error: IOException) {
        logger.warn("Could not read {}", path.fileName, error)
        empty
    } catch (error: IllegalArgumentException) {
        logger.warn("Ignoring unreadable {}", path.fileName, error)
        empty
    }

    override fun save(value: T) {
        try {
            super.save(value)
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
