package dev.gsm.features.economy

import dev.gsm.core.data.PriceService.BazaarPrice
import dev.gsm.core.data.PriceService.Snapshot
import dev.gsm.util.JsonStore
import kotlinx.serialization.KSerializer
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Path

internal class EconomyStore<T : Any>(resolvePath: () -> Path, serializer: KSerializer<T>, private val empty: T) {
    constructor(path: Path, serializer: KSerializer<T>, empty: T) : this({ path }, serializer, empty)

    private val path by lazy(resolvePath)
    private val data by lazy { JsonStore(path, "gsm-economy-", serializer, empty) { it == empty } }
    private val logger = LoggerFactory.getLogger(EconomyStore::class.java)
    private var loadAttempted = false

    @Synchronized
    fun load(): T = try {
        val store = data
        loadAttempted = true
        store.load()
    } catch (error: Exception) {
        if (error !is IOException && error !is IllegalArgumentException && error !is SecurityException) throw error
        logger.warn("could not read economy data", error)
        empty
    }

    @Synchronized
    fun save(value: T) {
        if (!loadAttempted) load()
        if (!loadAttempted) return
        try {
            data.save(value)
        } catch (error: Exception) {
            if (error !is IOException && error !is SecurityException) throw error
            logger.warn("could not save {}", path.fileName, error)
        }
    }
}

internal object EconomyPrices {
    fun buyCost(snapshot: Snapshot, id: String): Double? =
        snapshot.bazaar[id]?.buyPrice?.let(::positivePrice) ?: snapshot.lowestBinQuote(id)

    fun sellValue(snapshot: Snapshot, id: String, npcPrice: Double?): Double? =
        listOfNotNull(snapshot.bazaarSellQuote(id), snapshot.lowestBinQuote(id), npcPrice?.let(::positivePrice))
            .maxOrNull()

    fun positivePrice(price: Double): Double? = price.takeIf { it > 0.0 && it.isFinite() }

    fun bazaarQuote(snapshot: Snapshot, id: String): BazaarPrice? =
        snapshot.bazaar[id]?.takeIf { positivePrice(it.buyPrice) != null || positivePrice(it.sellPrice) != null }
}
