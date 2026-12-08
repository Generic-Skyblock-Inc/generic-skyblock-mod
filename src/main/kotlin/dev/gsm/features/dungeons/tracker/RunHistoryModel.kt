package dev.gsm.features.dungeons.tracker

import dev.gsm.features.dungeons.DungeonFloor
import dev.gsm.features.dungeons.tracker.RunTrackerLogic.Entry
import dev.gsm.features.dungeons.tracker.RunTrackerLogic.Options
import dev.gsm.features.dungeons.tracker.RunTrackerLogic.Totals
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.EnumSet
import java.util.Locale

internal enum class RunRange(val label: String) {
    SESSION("Session"),
    TODAY("Today"),
    WEEK("7 Days"),
    ALL("All"),
}

internal object RunHistoryModel {
    private const val WEEK_DAYS = 7L

    private val timeOfDay = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val dayOfYear = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
    private val dayWithYear = DateTimeFormatter.ofPattern("MMM d yyyy", Locale.ENGLISH)

    data class Filter(val range: RunRange, val floor: DungeonFloor?)

    class Source(
        val entries: List<Entry>,
        val options: Options,
        val sessionStartedAt: Long,
        val price: (String) -> Double?,
    )

    sealed interface Outcome {
        data class Opened(val chests: List<String>) : Outcome
        data object Unclaimed : Outcome
        data object Failed : Outcome
    }

    data class Pay(val coins: Double, val estimated: Boolean)

    data class Row(
        val run: TrackedRun,
        val day: String,
        val timeOfDay: String,
        val outcome: Outcome,
        val pay: Pay?,
        val downtimeMs: Long,
    )

    data class Day(val label: String, val totals: Totals, val rows: List<Row>)

    data class View(
        val filter: Filter,
        val floors: List<DungeonFloor>,
        val recorded: Int,
        val totals: Totals,
        val days: List<Day>,
        val summary: Summary,
    ) {
        fun row(startedAt: Long): Row? = days.firstNotNullOfOrNull { day -> day.rows.firstOrNull { it.run.startedAt == startedAt } }
    }

    sealed interface LootWorth {
        data class Priced(val coins: Double) : LootWorth
        data object Unpriced : LootWorth
        data object CountedByMeter : LootWorth
    }

    data class LootLine(val name: String, val id: String?, val count: Int, val worth: LootWorth) {
        val each: Double? get() = (worth as? LootWorth.Priced)?.takeIf { count > 0 }?.let { it.coins / count }
    }

    data class ChestDetail(val type: String, val cost: Double, val costEstimated: Boolean, val loot: List<LootLine>) {
        val profit: Double get() = loot.sumOf { (it.worth as? LootWorth.Priced)?.coins ?: 0.0 } - cost
    }

    data class MeterGain(val item: String, val itemId: String, val score: Int, val required: Int, val coins: Double?) {
        val fraction: Double get() = score.toDouble() / required
    }

    data class Detail(val chests: List<ChestDetail>, val meter: MeterGain?, val downtimeMs: Long)

    data class Summary(
        val loot: List<LootLine>,
        val chests: Int,
        val chestCost: Double,
        val costEstimated: Boolean,
        val meters: List<MeterGain>,
    )

    private data class LootKey(val id: String?, val name: String?, val coveredByMeter: Boolean)

    private class LootTally(val name: String, val id: String?, val coveredByMeter: Boolean) {
        var count = 0
        var coins = 0.0
        var priced = false

        fun line(): LootLine = LootLine(
            name, id, count,
            when {
                coveredByMeter -> LootWorth.CountedByMeter
                priced -> LootWorth.Priced(coins)
                else -> LootWorth.Unpriced
            },
        )
    }

    private data class MeterKey(val itemId: String, val required: Int)

    private class MeterTally(val item: String) {
        var score = 0
    }

    private val summaryOrder = compareBy<LootLine> {
        when (it.worth) {
            is LootWorth.Priced -> 0
            LootWorth.CountedByMeter -> 1
            LootWorth.Unpriced -> 2
        }
    }.thenByDescending { (it.worth as? LootWorth.Priced)?.coins ?: 0.0 }.thenBy { it.name }

    fun defaultRange(entries: List<Entry>, sessionStartedAt: Long): RunRange =
        if (entries.any { inSession(it, sessionStartedAt) }) RunRange.SESSION else RunRange.ALL

    fun build(source: Source, filter: Filter, now: Long, zone: ZoneId): View {
        val floors = source.entries.mapTo(EnumSet.noneOf(DungeonFloor::class.java)) { it.run.floor }.toList()
        val applied = filter.copy(floor = filter.floor?.takeIf { it in floors })
        val today = local(now, zone).toLocalDate()
        val since = source.sessionStartedAt.takeIf { applied.range == RunRange.SESSION }
        val firstDay = when (applied.range) {
            RunRange.TODAY -> today
            RunRange.WEEK -> today.minusDays(WEEK_DAYS - 1)
            RunRange.SESSION, RunRange.ALL -> null
        }
        val rangeStart = firstDay?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()
        val shown = source.entries.filter { entry ->
            (applied.floor == null || entry.run.floor == applied.floor) &&
                (since == null || inSession(entry, since)) &&
                (rangeStart == null || entry.run.startedAt >= rangeStart)
        }
        val days = shown.sortedByDescending { it.run.startedAt }
            .groupBy { local(it.run.startedAt, zone).toLocalDate() }
            .map { (date, entries) ->
                Day(
                    dayLabel(date, today),
                    RunTrackerLogic.summarize(entries, source.options, since, source.price),
                    entries.map { row(it, dayLabel(date, today), source, since, zone) },
                )
            }
        return View(
            applied, floors, source.entries.size, RunTrackerLogic.summarize(shown, source.options, since, source.price), days,
            summary(shown.map(Entry::run), source.options.countMeter, source.price),
        )
    }

    private fun summary(runs: List<TrackedRun>, countMeter: Boolean, price: (String) -> Double?): Summary {
        val loot = LinkedHashMap<LootKey, LootTally>()
        val meters = LinkedHashMap<MeterKey, MeterTally>()
        var chests = 0
        var chestCost = 0.0
        var costEstimated = false
        for (run in runs) {
            val share = run.meter?.takeIf { countMeter }
            for (chest in run.chests) {
                chests++
                chestCost += chest.cost
                costEstimated = costEstimated || chest.costEstimated
                for (drop in chest.loot) {
                    val covered = coveredByMeter(drop, share)
                    val key = if (drop.id == null) LootKey(null, drop.name, covered) else LootKey(drop.id, null, covered)
                    val tally = loot.getOrPut(key) { LootTally(drop.name, drop.id, covered) }
                    tally.count += drop.count
                    if (drop.coins != null) {
                        tally.coins += drop.coins
                        tally.priced = true
                    }
                }
            }
            if (share != null) meters.getOrPut(MeterKey(share.itemId, share.required)) { MeterTally(share.item) }.score += share.score
        }
        val gains = meters.map { (key, tally) ->
            MeterGain(tally.item, key.itemId, tally.score, key.required, price(key.itemId)?.times(tally.score.toDouble() / key.required))
        }
        return Summary(
            loot.values.map(LootTally::line).sortedWith(summaryOrder), chests, chestCost, costEstimated,
            gains.sortedByDescending(MeterGain::fraction),
        )
    }

    fun detail(row: Row, countMeter: Boolean, price: (String) -> Double?): Detail {
        val run = row.run
        val share = run.meter?.takeIf { countMeter }
        val chests = run.chests.map { chest ->
            ChestDetail(chest.type, chest.cost, chest.costEstimated, chest.loot.map { loot ->
                val worth = when {
                    coveredByMeter(loot, share) -> LootWorth.CountedByMeter
                    loot.coins == null -> LootWorth.Unpriced
                    else -> LootWorth.Priced(loot.coins)
                }
                LootLine(loot.name, loot.id, loot.count, worth)
            })
        }
        val meter = share?.let {
            val coins = price(it.itemId)?.let { _ -> RunTrackerLogic.value(run, countMeter, price).meter }
            MeterGain(it.item, it.itemId, it.score, it.required, coins)
        }
        return Detail(chests, meter, row.downtimeMs)
    }

    private fun coveredByMeter(loot: TrackedLoot, share: MeterShare?): Boolean = share != null && loot.id == share.itemId

    private fun row(entry: Entry, day: String, source: Source, since: Long?, zone: ZoneId): Row {
        val run = entry.run
        val totals = RunTrackerLogic.summarize(listOf(entry), source.options, since, source.price)
        val outcome = when {
            run.chests.isNotEmpty() -> Outcome.Opened(run.chests.map(TrackedChest::type))
            run.completed -> Outcome.Unclaimed
            else -> Outcome.Failed
        }
        val paid = run.chests.isNotEmpty() || totals.meterProfit != 0.0
        val pay = if (paid) Pay(totals.profit, totals.estimated) else null
        return Row(run, day, timeOfDay.format(local(run.startedAt, zone)), outcome, pay, totals.downtimeMs)
    }

    private fun inSession(entry: Entry, sessionStartedAt: Long): Boolean = entry.run.endedAt >= sessionStartedAt

    private fun local(millis: Long, zone: ZoneId): ZonedDateTime = Instant.ofEpochMilli(millis).atZone(zone)

    private fun dayLabel(date: LocalDate, today: LocalDate): String = when {
        date == today -> "Today"
        date == today.minusDays(1) -> "Yesterday"
        date.year == today.year -> dayOfYear.format(date)
        else -> dayWithYear.format(date)
    }
}
