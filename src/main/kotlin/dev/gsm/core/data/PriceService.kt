package dev.gsm.core.data

import dev.gsm.core.config.GsmPaths
import dev.gsm.core.net.BoundedBody
import dev.gsm.core.net.GsmBackendUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class PriceService internal constructor(
    bazaarUrl: String,
    lowestBinUrls: List<String>,
    private val binHistory: BinHistoryStore? = null,
) : AutoCloseable {
    constructor() : this(
        "https://api.hypixel.net/v2/skyblock/bazaar",
        listOf("${GsmBackendUrl.resolve()}/api/prices/lowestbin", "https://api.eliteskyblock.com/resources/auctions/neu"),
        BinHistoryStore({ GsmPaths.default.run { resolveFile(binHistoryFile) } }),
    )

    data class BazaarPrice(
        val buyPrice: Double,
        val sellPrice: Double,
        val bestBid: Double? = null,
        val bestAsk: Double? = null,
    )

    data class Snapshot internal constructor(
        val bazaar: Map<String, BazaarPrice>,
        val lowestBin: Map<String, Double>,
        val snapshotVersion: Long = 0,
    ) {
        fun unitPrice(id: String): Double? = bazaarSellQuote(id) ?: lowestBinQuote(id)

        internal fun bazaarSellQuote(id: String): Double? = bazaar[id]?.sellPrice?.takeIf { it > 0.0 && it.isFinite() }

        internal fun lowestBinQuote(id: String): Double? = lowestBin[id]?.takeIf { it > 0.0 && it.isFinite() }
    }

    private val logger = LoggerFactory.getLogger(PriceService::class.java)
    private val lifetime = SupervisorJob()
    private val scope = CoroutineScope(lifetime + Dispatchers.IO)
    private val client = lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build() }
    private val closed = AtomicBoolean()

    init {
        lifetime.invokeOnCompletion {
            if (client.isInitialized()) client.value.shutdownNow()
        }
    }

    private val snapshots = AtomicReference(Snapshot(emptyMap(), emptyMap()))

    internal val snapshot: Snapshot get() = currentSnapshot()

    val snapshotVersion: Long get() = currentSnapshot().snapshotVersion

    fun currentSnapshot(): Snapshot = snapshots.get()

    private val bazaarFeed = Feed(listOf(bazaarUrl)) { root ->
        check((root["success"] as? JsonPrimitive)?.booleanOrNull == true) { "Bazaar response failed" }
        val products = root["products"] as? JsonObject ?: error("Missing Bazaar products")
        val prices = buildMap {
            for ((id, value) in products) {
                val product = value as? JsonObject ?: continue
                val status = product["quick_status"] as? JsonObject ?: continue
                val buy = status["buyPrice"].price() ?: continue
                val sell = status["sellPrice"].price() ?: continue
                val bid = product["sell_summary"].orderPrices().maxOrNull()
                val ask = product["buy_summary"].orderPrices().minOrNull()
                put(id, BazaarPrice(buy, sell, bestBid = bid, bestAsk = ask))
            }
        }
        check(prices.isNotEmpty()) { "Empty Bazaar prices" }
        snapshots.updateAndGet { it.copy(bazaar = prices, snapshotVersion = it.snapshotVersion + 1) }
    }

    private val lowestBinFeed = Feed(lowestBinUrls, binHistory?.let { it::loadIfNeeded }) { root ->
        val prices = buildMap {
            for ((id, amount) in root) amount.price()?.takeIf { it > 0.0 }?.let { put(id, it) }
        }
        check(prices.isNotEmpty()) { "Empty lowest BIN prices" }
        snapshots.updateAndGet { it.copy(lowestBin = prices, snapshotVersion = it.snapshotVersion + 1) }
        binHistory?.record(System.currentTimeMillis(), prices)
    }

    val binHistoryVersion: Long get() = binHistory?.history?.version ?: 0

    fun averageLowestBin(id: String, window: AvgBinWindow): Double? =
        binHistory?.history?.average(id, window, System.currentTimeMillis())

    fun averageLowestBins(window: AvgBinWindow): Map<String, Double> =
        binHistory?.history?.averages(window, System.currentTimeMillis()).orEmpty()

    fun bazaarPrice(id: String): BazaarPrice? = snapshot.bazaar[id]

    fun price(id: String): Pair<String, Double>? {
        val current = snapshot
        return current.bazaarSellQuote(id)?.let { "Bazaar" to it } ?: current.lowestBinQuote(id)?.let { "LBIN" to it }
    }

    fun refreshIfDue() {
        if (closed.get()) return
        bazaarFeed.refreshIfDue()
        lowestBinFeed.refreshIfDue()
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) scope.cancel()
    }

    private inner class Feed(
        urls: List<String>,
        private val beforeRefresh: (() -> Unit)? = null,
        private val publish: (JsonObject) -> Unit,
    ) {
        private val requests = urls.map {
            HttpRequest.newBuilder(URI.create(it)).timeout(Duration.ofSeconds(20)).GET().build()
        }
        private val refreshing = AtomicBoolean()

        @Volatile
        private var lastAttempt: Long? = null

        fun refreshIfDue() {
            val now = System.nanoTime()
            if (lastAttempt?.let { now - it < REFRESH_INTERVAL } == true || !refreshing.compareAndSet(false, true)) return
            if (lastAttempt?.let { now - it < REFRESH_INTERVAL } == true) {
                refreshing.set(false)
                return
            }
            lastAttempt = now
            scope.launch {
                try {
                    beforeRefresh?.invoke()
                    val failures = mutableListOf<String>()
                    for (request in requests) {
                        if (closed.get()) return@launch
                        try {
                            val response = runInterruptible {
                                BoundedBody.send(client.value, request, HttpResponse.BodyHandlers.ofString(), MAX_BODY_BYTES)
                            }
                            check(response.statusCode() == 200) { "HTTP ${response.statusCode()}" }
                            val root = Json.parseToJsonElement(response.body()) as? JsonObject
                                ?: error("Expected a JSON object")
                            if (!closed.get()) publish(root)
                            return@launch
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            failures += "${request.uri()}: ${failure.message}"
                        }
                    }
                    if (!closed.get()) logger.warn("Could not refresh prices: {}", failures.joinToString("; "))
                } finally {
                    refreshing.set(false)
                }
            }
        }
    }

    private fun JsonElement?.price(): Double? =
        (this as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it >= 0.0 }

    private fun JsonElement?.orderPrices(): Sequence<Double> =
        (this as? JsonArray).orEmpty().asSequence().mapNotNull {
            (it as? JsonObject)?.get("pricePerUnit").price()?.takeIf { price -> price > 0.0 }
        }

    private companion object {
        val REFRESH_INTERVAL = Duration.ofMinutes(10).toNanos()
        const val MAX_BODY_BYTES = 16 * 1024 * 1024
    }
}
