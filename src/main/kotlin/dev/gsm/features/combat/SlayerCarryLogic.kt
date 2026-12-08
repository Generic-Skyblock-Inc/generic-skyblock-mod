package dev.gsm.features.combat

import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.JsonStore
import dev.gsm.util.SkyBlockNumbers
import dev.gsm.util.formatCoins
import dev.gsm.util.formatSecondsTenths
import dev.gsm.util.stripFormatting
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.nio.file.Path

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

    fun lines(book: CarryBook): List<HudLine> = buildList {
        for (client in book.clients) {
            val payment = when {
                client.owed > 0 -> Payment("${formatCoins(client.paid.toDouble())}/${formatCoins(client.owed.toDouble())}", client.paid >= client.owed)
                client.paid > 0 -> Payment(formatCoins(client.paid.toDouble()), paidInFull = true)
                else -> null
            }
            add(clientLine(client.name, client.done, client.requested, client.averageKillMs?.let(::formatSecondsTenths), payment))
        }
        for ((name, kills) in book.strangers) add(strangerLine(name, kills.size, formatSecondsTenths(kills.average().toLong())))
        book.lastKill?.let { add(lastKillLine(it.owner, formatSecondsTenths(it.millis))) }
    }

    data class Payment(val text: String, val paidInFull: Boolean)

    fun clientLine(name: String, done: Int, requested: Int, average: String?, payment: Payment?): HudLine = HudLine(buildList {
        addAll(HudText.line(name, "$done/$requested", HudText.progressColor(done, requested)).spans)
        average?.let { add(HudSpan(", $it avg", HudText.MUTED)) }
        payment?.let {
            add(HudSpan(", paid ", HudText.LABEL))
            add(HudSpan(it.text, if (it.paidInFull) HudText.GOOD else HudText.COINS))
        }
    })

    fun strangerLine(name: String, kills: Int, average: String): HudLine = HudLine(
        HudText.line(name, "$kills ${if (kills == 1) "kill" else "kills"}").spans + HudSpan(", $average avg", HudText.MUTED),
    )

    fun lastKillLine(owner: String, time: String): HudLine = HudLine(
        HudText.line("last", "$owner ").spans + HudSpan(time, HudText.AQUA),
    )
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

internal class SlayerCarryStore(path: Path) {
    private val data = JsonStore<List<CarryClient>>(
        path, "gsm-slayer-carries-", ListSerializer(CarryClient.serializer()), emptyList(), List<CarryClient>::isEmpty,
    )

    fun load(): List<CarryClient> = data.load().filter { it.name.isNotBlank() && it.requested > 0 }

    fun save(clients: List<CarryClient>) = data.save(clients)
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
