package dev.gsm.features.fishing

import dev.gsm.util.stripFormatting

internal class EfficiencyCounts {
    var catches = 0
        private set
    var seaCreatureCatches = 0
        private set
    var seaCreatures = 0
        private set
    var doubleHooks = 0
        private set

    val doubleHookPercent: Double? get() = if (seaCreatureCatches == 0) null else doubleHooks * 100.0 / seaCreatureCatches

    fun reeled() {
        catches++
    }

    fun seaCreature(quantity: Int) {
        seaCreatureCatches++
        seaCreatures += quantity
        if (quantity > 1) doubleHooks++
    }

    fun reset() {
        catches = 0
        seaCreatureCatches = 0
        seaCreatures = 0
        doubleHooks = 0
    }
}

internal class FestivalSharks {
    private val counts = linkedMapOf<String, Int>()
    private var startedAt: Long? = null

    val total: Int get() = counts.values.sum()

    fun count(shark: String): Int = counts[shark] ?: 0

    fun caught(creature: String, quantity: Int, now: Long): Boolean {
        if (creature !in SHARKS) return false
        expire(now)
        if (startedAt == null) startedAt = now
        counts[creature] = count(creature) + quantity
        return true
    }

    fun expire(now: Long) {
        val started = startedAt ?: return
        if (now - started > FESTIVAL_MS) reset()
    }

    fun reset() {
        counts.clear()
        startedAt = null
    }

    companion object {
        const val GREAT_WHITE = "Great White Shark"
        val SHARKS = listOf(GREAT_WHITE, "Tiger Shark", "Blue Shark", "Nurse Shark")
        private const val FESTIVAL_MS = 61 * 60_000L
        private const val ENDED = "FISHING FESTIVAL The festival has concluded! Time to dry off and repair your rods!"

        fun ended(raw: String): Boolean = stripFormatting(raw).trim() == ENDED
    }
}

internal class Streak {
    var current = 0
        private set

    fun extend() {
        current++
    }

    fun end(): Int = current.also { current = 0 }
}

internal enum class FishingRecord(val key: String, val label: String) {
    FESTIVAL_SHARKS("festival_sharks", "sharks in one festival"),
    FESTIVAL_GREAT_WHITES("festival_great_whites", "great whites in one festival"),
    DOUBLE_HOOK_STREAK("double_hook_streak", "double hook streak"),
    TREASURE_STREAK("treasure_streak", "treasure streak"),
    GREAT_TREASURE_STREAK("great_treasure_streak", "great or better treasure streak"),
    OUTSTANDING_TREASURE_STREAK("outstanding_treasure_streak", "outstanding treasure streak"),
}

internal object PersonalBests {
    data class Improvement(val record: FishingRecord, val previous: Int, val amount: Int)

    fun offer(records: MutableMap<String, PersonalBest>, record: FishingRecord, amount: Int, at: Long): Improvement? {
        if (amount <= 0) return null
        val best = records.getOrPut(record.key) { PersonalBest() }
        if (amount <= best.amount) return null
        val previous = best.amount
        best.amount = amount
        best.at = at
        return Improvement(record, previous, amount)
    }
}

internal class TreasureStreaks {
    private val any = Streak()
    private val great = Streak()
    private val outstanding = Streak()

    fun reel(result: ReelResult): List<Pair<FishingRecord, Int>> = buildList {
        when (result) {
            ReelResult.Other -> {
                add(FishingRecord.TREASURE_STREAK to any.end())
                add(FishingRecord.GREAT_TREASURE_STREAK to great.end())
                add(FishingRecord.OUTSTANDING_TREASURE_STREAK to outstanding.end())
            }
            is ReelResult.Treasure -> {
                any.extend()
                if (result.tier == TreasureTier.GREAT || result.tier == TreasureTier.OUTSTANDING) great.extend()
                else add(FishingRecord.GREAT_TREASURE_STREAK to great.end())
                if (result.tier == TreasureTier.OUTSTANDING) outstanding.extend()
                else add(FishingRecord.OUTSTANDING_TREASURE_STREAK to outstanding.end())
            }
        }
    }.filter { it.second > 0 }

    fun clear() {
        any.end()
        great.end()
        outstanding.end()
    }
}
