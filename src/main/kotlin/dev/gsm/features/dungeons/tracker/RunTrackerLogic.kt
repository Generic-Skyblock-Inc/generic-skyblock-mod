package dev.gsm.features.dungeons.tracker

import dev.gsm.features.dungeons.CroesusLogic.RunIdentity
import dev.gsm.features.dungeons.DungeonFloor
import dev.gsm.util.hourlyRate

internal object RunTrackerLogic {
    const val CROESUS_WINDOW_MS = 48 * 3_600_000L
    const val MAX_RUNS = 5_000
    private const val CHESTS_PER_RUN = 2
    private const val S_GRADE_SHARE_PERCENT = 70

    data class Options(val countDowntime: Boolean, val downtimeLimitMs: Long, val countMeter: Boolean)
    data class Entry(val run: TrackedRun, val downtimeMs: Long)

    data class RunValue(val chests: Double, val meter: Double, val estimated: Boolean) {
        val total: Double get() = chests + meter
    }

    data class Totals(
        val runs: Int,
        val runMs: Long,
        val downtimeMs: Long,
        val chestProfit: Double,
        val meterProfit: Double,
        val unclaimed: Int,
        val estimated: Boolean,
    ) {
        val profit: Double get() = chestProfit + meterProfit
        val timeMs: Long get() = runMs + downtimeMs
        val perHour: Double? get() = hourlyRate(profit, timeMs)
        val averageRunMs: Long? get() = if (runs == 0) null else runMs / runs
    }

    sealed interface ChestTarget {
        data class Live(val runStartedAt: Long) : ChestTarget
        data class Croesus(val identity: RunIdentity) : ChestTarget
    }

    fun meterScore(score: Int, grade: String): Int = when (grade) {
        "S+" -> score
        "S" -> score * S_GRADE_SHARE_PERCENT / 100
        else -> 0
    }

    fun meterShare(selection: MeterSelection?, score: Int, grade: String): MeterShare? {
        val gained = meterScore(score, grade)
        if (selection == null || gained <= 0 || selection.required <= 0) return null
        return MeterShare(selection.item, selection.itemId, gained, selection.required)
    }

    fun entries(runs: List<TrackedRun>, downtimeLimitMs: Long): List<Entry> {
        var previousEnd: Long? = null
        return runs.sortedBy(TrackedRun::startedAt).map { run ->
            val gap = previousEnd?.let { run.startedAt - it } ?: 0
            previousEnd = run.endedAt
            Entry(run, if (gap in 1..downtimeLimitMs) gap else 0)
        }
    }

    fun value(run: TrackedRun, countMeter: Boolean, price: (String) -> Double?): RunValue {
        val share = run.meter?.takeIf { countMeter }
        var chests = 0.0
        var estimated = false
        for (chest in run.chests) {
            chests -= chest.cost
            if (chest.costEstimated) estimated = true
            for (loot in chest.loot) {
                if (share != null && loot.id == share.itemId) continue
                if (loot.coins == null) estimated = true else chests += loot.coins
            }
        }
        val meter = share?.let { price(it.itemId)?.times(it.fraction) }
        if (share != null && meter == null) estimated = true
        return RunValue(chests, meter ?: 0.0, estimated)
    }

    fun summarize(entries: List<Entry>, options: Options, since: Long?, price: (String) -> Double?): Totals {
        var runMs = 0L
        var downtimeMs = 0L
        var chestProfit = 0.0
        var meterProfit = 0.0
        var unclaimed = 0
        var estimated = false
        for ((run, downtime) in entries) {
            runMs += run.durationMs
            if (options.countDowntime) {
                downtimeMs += if (since == null) downtime else minOf(downtime, run.startedAt - since).coerceAtLeast(0)
            }
            val value = value(run, options.countMeter, price)
            chestProfit += value.chests
            meterProfit += value.meter
            estimated = estimated || value.estimated
            if (run.completed && run.chests.isEmpty()) unclaimed++
        }
        return Totals(entries.size, runMs, downtimeMs, chestProfit, meterProfit, unclaimed, estimated)
    }

    fun attach(runs: List<TrackedRun>, target: ChestTarget, chest: TrackedChest, usesKey: Boolean): List<TrackedRun>? {
        val run = when (target) {
            is ChestTarget.Live -> runs.firstOrNull { it.startedAt == target.runStartedAt && accepts(it, chest) }
            is ChestTarget.Croesus -> {
                val open = runs.filter {
                    matches(it.floor, target.identity) && accepts(it, chest) && chest.openedAt - it.endedAt in 0..CROESUS_WINDOW_MS
                }
                val expectedChests = if (usesKey) 1 else 0
                (open.filter { it.chests.size == expectedChests }.ifEmpty { open }).maxByOrNull(TrackedRun::endedAt)
            }
        } ?: return null
        return runs.map { if (it === run) it.copy(chests = it.chests + chest) else it }
    }

    fun trimmed(runs: List<TrackedRun>): List<TrackedRun> =
        if (runs.size <= MAX_RUNS) runs else runs.sortedBy(TrackedRun::startedAt).takeLast(MAX_RUNS)

    private fun accepts(run: TrackedRun, chest: TrackedChest): Boolean =
        run.completed && run.chests.size < CHESTS_PER_RUN && run.chests.none { it.type == chest.type }

    private fun matches(floor: DungeonFloor, identity: RunIdentity): Boolean {
        val master = floor.name.startsWith('M')
        val number = floor.name.drop(1).toIntOrNull() ?: 0
        return master == identity.master && (identity.floor == null || identity.floor == number)
    }
}
