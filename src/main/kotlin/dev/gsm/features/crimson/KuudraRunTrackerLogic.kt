package dev.gsm.features.crimson

import dev.gsm.features.crimson.KuudraChestProfit.Chest
import dev.gsm.features.crimson.KuudraChestProfit.Cost
import dev.gsm.features.crimson.KuudraChestProfit.Key
import dev.gsm.features.crimson.KuudraChestProfit.Reward
import dev.gsm.util.cleanText
import dev.gsm.util.hourlyRate
import dev.gsm.util.sumDurationTokens
import kotlinx.serialization.Serializable

@Serializable
internal data class KuudraLoot(val name: String, val id: String? = null, val count: Int = 1, val lore: List<String> = emptyList()) {
    val reward: Reward get() = Reward(name, id, count, lore)
}

@Serializable
internal data class KuudraClaim(
    val run: Long,
    val tier: Key?,
    val chest: Chest,
    val claimedAt: Long,
    val loot: Double = 0.0,
    val cost: Double = 0.0,
    val reroll: Boolean = false,
    val essence: Double = 1.0,
    val unpricedLoot: List<KuudraLoot> = emptyList(),
    val unpricedCost: List<KuudraLoot> = emptyList(),
) {
    val profit: Double get() = loot - cost
    val unpriced: Int get() = unpricedLoot.size + unpricedCost.size
}

@Serializable
internal data class KuudraRun(
    val tier: Key?,
    val startedAt: Long,
    val endedAt: Long,
    val completed: Boolean,
    val fromStart: Boolean,
) {
    val durationMs: Long get() = endedAt - startedAt
}

@Serializable
internal data class KuudraHistory(val runs: List<KuudraRun> = emptyList(), val claims: List<KuudraClaim> = emptyList())

internal class KuudraPrices(val sell: (String) -> Double?, val buy: (String) -> Double?, val loaded: Boolean)

internal object KuudraRunChat {
    sealed interface Line {
        data class Ended(val completed: Boolean) : Line
        data class Time(val ms: Long) : Line
        data class Claimed(val chest: Chest) : Line
        data object KismetUsed : Line
    }

    private val time = Regex("""Time: ((?:\d+[hms] ?)+)""")
    private val timePart = Regex("""(\d+)([hms])""")
    private val claimed = Regex("""(FREE|PAID) CHEST REWARDS""")

    fun parse(raw: String): Line? {
        val line = cleanText(raw)
        time.matchEntire(line)?.let { match -> return sumDurationTokens(timePart.findAll(match.groupValues[1]))?.let(Line::Time) }
        claimed.matchEntire(line)?.let { return Line.Claimed(Chest.valueOf(it.groupValues[1])) }
        return when (line) {
            "KUUDRA DOWN!" -> Line.Ended(completed = true)
            "DEFEAT" -> Line.Ended(completed = false)
            "You used a Kismet Feather!" -> Line.KismetUsed
            else -> null
        }
    }
}

internal class KuudraRunRecorder {
    private var startedAt: Long? = null
    private var startTier: Key? = null
    private var ended: KuudraRun? = null
    private var timed = false

    fun started(tier: Key?, now: Long) {
        reset()
        startedAt = now
        startTier = tier
    }

    fun ended(completed: Boolean, tier: Key?, now: Long): KuudraRun? {
        if (ended != null) return null
        val seen = startedAt?.takeIf { it <= now }
        return KuudraRun(tier ?: startTier, seen ?: now, now, completed, fromStart = seen != null).also { ended = it }
    }

    fun timed(officialMs: Long): KuudraRun? {
        val run = ended?.takeUnless { timed } ?: return null
        timed = true
        return run.copy(startedAt = run.endedAt - officialMs)
    }

    fun reset() {
        startedAt = null
        startTier = null
        ended = null
        timed = false
    }
}

internal object KuudraRunStats {
    const val MAX_RUNS = 5_000
    const val MAX_CLAIMS = 10_000
    const val BREAK_LIMIT_MS = 10 * 60_000L
    private const val KISMET_ID = "KISMET_FEATHER"

    data class Totals(
        val completed: Int,
        val failed: Int,
        val claimed: Int,
        val runMs: Long,
        val downtimeMs: Long,
        val averageMs: Long?,
        val bestMs: Long?,
        val profit: Double,
        val unpriced: Int,
    ) {
        val runs: Int get() = completed + failed
        val timeMs: Long get() = runMs + downtimeMs
        val perHour: Double? get() = hourlyRate(profit, timeMs)
        val perRun: Double? get() = if (claimed == 0) null else profit / claimed
    }

    fun summarize(history: KuudraHistory, since: Long?): Totals = summarize(history.runs, history.claims, since)

    fun byTier(history: KuudraHistory, since: Long?): Map<Key, Totals> =
        Key.entries.associateWith { tier ->
            summarize(history.runs.filter { it.tier == tier }, history.claims.filter { it.tier == tier }, since)
        }.filterValues { it.runs > 0 || it.claimed > 0 }

    fun record(history: KuudraHistory, run: KuudraRun): KuudraHistory {
        val runs = history.runs.filterNot { it.endedAt == run.endedAt } + run
        return history.copy(runs = if (runs.size <= MAX_RUNS) runs else runs.sortedBy(KuudraRun::startedAt).takeLast(MAX_RUNS))
    }

    fun claim(run: Long, tier: Key?, chest: Chest, at: Long, rewards: List<Reward>, cost: Cost, essence: Double, prices: KuudraPrices): KuudraClaim =
        priced(
            KuudraClaim(
                run, tier, chest, at, cost = cost.coins.toDouble(), essence = essence,
                unpricedLoot = rewards.map { KuudraLoot(it.name, it.marketId, it.count, it.lore) },
                unpricedCost = listOfNotNull(cost.key?.let { KuudraLoot(it.label, it.id, cost.keyCount) }),
            ),
            prices,
        )

    fun reroll(run: Long, tier: Key?, chest: Chest, at: Long, prices: KuudraPrices): KuudraClaim =
        priced(KuudraClaim(run, tier, chest, at, reroll = true, unpricedCost = listOf(KuudraLoot("Kismet Feather", KISMET_ID))), prices)

    fun add(history: KuudraHistory, claim: KuudraClaim): KuudraHistory? {
        if (!claim.reroll && history.claims.any { !it.reroll && it.run == claim.run && it.chest == claim.chest }) return null
        return history.copy(claims = (history.claims + claim).takeLast(MAX_CLAIMS))
    }

    fun repriced(history: KuudraHistory, prices: KuudraPrices): KuudraHistory? {
        if (history.claims.none { it.unpriced > 0 }) return null
        val claims = history.claims.map { priced(it, prices) }
        return if (claims == history.claims) null else history.copy(claims = claims)
    }

    private fun priced(claim: KuudraClaim, prices: KuudraPrices): KuudraClaim {
        if (claim.unpriced == 0) return claim
        val loot = KuudraChestProfit.calculate(claim.unpricedLoot.map(KuudraLoot::reward), Cost(), prices.sell, claim.essence).rewardValues
        val cost = claim.unpricedCost.map { costValue(it, prices) }
        return claim.copy(
            loot = claim.loot + loot.sumOf { it ?: 0.0 },
            cost = claim.cost + cost.sumOf { it ?: 0.0 },
            unpricedLoot = claim.unpricedLoot.filterIndexed { index, _ -> loot[index] == null },
            unpricedCost = claim.unpricedCost.filterIndexed { index, _ -> cost[index] == null },
        )
    }

    private fun costValue(item: KuudraLoot, prices: KuudraPrices): Double? {
        val key = KuudraChestProfit.keyById(item.id)
        val unit = when {
            key == null -> item.id?.let(prices.buy)
            prices.loaded -> KuudraChestProfit.keyPrice(key, prices.sell, prices.buy).coins
            else -> null
        }
        return unit?.times(item.count)
    }

    private fun summarize(runs: List<KuudraRun>, claims: List<KuudraClaim>, since: Long?): Totals {
        var completed = 0
        var failed = 0
        var runMs = 0L
        var downtimeMs = 0L
        var timed = 0
        var timedMs = 0L
        var bestMs: Long? = null
        var previousEnd: Long? = null
        for (run in runs.sortedBy(KuudraRun::startedAt)) {
            val gap = previousEnd?.let { run.startedAt - it } ?: 0L
            previousEnd = run.endedAt
            if (since != null && run.endedAt < since) continue
            val downtime = if (gap in 1..BREAK_LIMIT_MS) gap else 0L
            downtimeMs += if (since == null) downtime else minOf(downtime, run.startedAt - since).coerceAtLeast(0)
            runMs += run.durationMs
            if (!run.completed) {
                failed++
                continue
            }
            completed++
            if (run.fromStart && run.durationMs > 0) {
                timed++
                timedMs += run.durationMs
                bestMs = minOf(bestMs ?: run.durationMs, run.durationMs)
            }
        }
        val counted = claims.filter { since == null || it.claimedAt >= since }
        val claimed = counted.filterNot(KuudraClaim::reroll).map(KuudraClaim::run).distinct().size
        val averageMs = if (timed == 0) null else timedMs / timed
        return Totals(completed, failed, claimed, runMs, downtimeMs, averageMs, bestMs, counted.sumOf { it.profit }, counted.sumOf { it.unpriced })
    }
}
