package dev.gsm.features.slayers

import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import java.util.Locale

internal object SlayerCarryLogic {
    private val spawnedBy = Regex("""^Spawned by: (\w{1,16})$""")
    private val ownerTag = Regex("""^(\w{1,16})'s? SLAYER BOSS$""")
    private val tradeCompleted = Regex("""^Trade completed with (?:\[[^]]+] )?(\w{1,16})!$""")
    private val coinsGained = Regex("""^\+ ([\d.,]+[kKmMbB]?) coins$""")

    fun owner(raw: String): String? {
        val name = stripFormatting(raw).trim()
        return (spawnedBy.matchEntire(name) ?: ownerTag.matchEntire(name))?.groupValues?.get(1)
    }

    fun tradePartner(raw: String): String? = tradeCompleted.matchEntire(stripFormatting(raw).trim())?.groupValues?.get(1)

    fun tradedCoins(raw: String): Long? =
        coinsGained.matchEntire(stripFormatting(raw).trim())?.groupValues?.get(1)?.let(::parseCoins)

    fun parseCoins(text: String): Long? =
        SkyBlockNumbers.parseCompactNumber(text)?.takeIf { it >= 0 }?.toLong()

    fun seconds(millis: Long): String = String.format(Locale.ROOT, "%.1fs", millis / 1_000.0)

    fun lines(book: CarryBook): List<String> = buildList {
        for (client in book.clients) {
            val parts = mutableListOf("${client.name}: ${client.done}/${client.requested}")
            client.averageKillMs?.let { parts += "${seconds(it)} avg" }
            if (client.owed > 0) parts += "paid ${formatCoins(client.paid.toDouble())}/${formatCoins(client.owed.toDouble())}"
            else if (client.paid > 0) parts += "paid ${formatCoins(client.paid.toDouble())}"
            add(parts.joinToString(" · "))
        }
        for ((name, kills) in book.strangers) {
            add("$name: ${kills.size} ${if (kills.size == 1) "kill" else "kills"} · ${seconds(kills.average().toLong())} avg")
        }
        book.lastKill?.let { add("last: ${it.owner} ${seconds(it.millis)}") }
    }
}

@Serializable
internal data class CarryClient(
    val name: String,
    val requested: Int,
    val done: Int = 0,
    val paid: Long = 0,
    val pricePer: Long = 0,
    val killMs: List<Long> = emptyList(),
) {
    val owed: Long get() = requested.toLong() * pricePer
    val finished: Boolean get() = done >= requested
    val averageKillMs: Long? get() = killMs.takeIf { it.isNotEmpty() }?.average()?.toLong()
}

internal data class CarryKill(val owner: String, val label: String, val millis: Long)

internal class CarryBook(clients: List<CarryClient> = emptyList()) {
    private val byName = linkedMapOf<String, CarryClient>()
    private val strangerKills = linkedMapOf<String, MutableList<Long>>()

    init {
        clients.forEach { byName[it.name.lowercase()] = it }
    }

    val clients: List<CarryClient> get() = byName.values.toList()
    val strangers: Map<String, List<Long>> get() = strangerKills
    var lastKill: CarryKill? = null
        private set

    fun add(name: String, count: Int, pricePer: Long?): CarryClient {
        require(count > 0)
        val key = name.lowercase()
        val existing = byName[key]
        val client = existing?.copy(requested = existing.requested + count, pricePer = pricePer ?: existing.pricePer)
            ?: CarryClient(name, count, pricePer = pricePer ?: 0)
        byName[key] = client
        return client
    }

    fun remove(name: String): Boolean = byName.remove(name.lowercase()) != null

    fun pay(name: String, coins: Long): CarryClient? {
        val key = name.lowercase()
        val client = byName[key] ?: return null
        return client.copy(paid = client.paid + coins).also { byName[key] = it }
    }

    fun record(kill: CarryKill, countStrangers: Boolean): CarryClient? {
        val key = kill.owner.lowercase()
        val client = byName[key]
        if (client == null) {
            if (!countStrangers) return null
            strangerKills.getOrPut(kill.owner) { mutableListOf() } += kill.millis
            lastKill = kill
            return null
        }
        lastKill = kill
        return client.copy(done = client.done + 1, killMs = client.killMs + kill.millis).also { byName[key] = it }
    }

    fun clear() {
        byName.clear()
        strangerKills.clear()
        lastKill = null
    }
}

internal class CarryBossWatch {
    data class Spot(val x: Double, val y: Double, val z: Double) {
        fun distanceSq(other: Spot): Double {
            val dx = x - other.x
            val dy = y - other.y
            val dz = z - other.z
            return dx * dx + dy * dy + dz * dz
        }
    }

    private data class Boss(val owner: String, val label: String, val since: Long, var spot: Spot)

    private val bosses = mutableMapOf<Int, Boss>()

    val tracked: Set<Int> get() = bosses.keys

    fun seen(id: Int, owner: String, label: String, spot: Spot, now: Long) {
        bosses.getOrPut(id) { Boss(owner, label, now, spot) }.spot = spot
    }

    fun update(locate: (Int) -> Spot?, player: Spot, now: Long): List<CarryKill> {
        val kills = mutableListOf<CarryKill>()
        val iterator = bosses.iterator()
        while (iterator.hasNext()) {
            val (id, boss) = iterator.next()
            val spot = locate(id)
            if (spot != null) {
                boss.spot = spot
                continue
            }
            iterator.remove()
            if (boss.spot.distanceSq(player) <= KILL_RANGE * KILL_RANGE) kills += CarryKill(boss.owner, boss.label, now - boss.since)
        }
        return kills
    }

    fun clear() = bosses.clear()

    private companion object {
        const val KILL_RANGE = 24.0
    }
}
