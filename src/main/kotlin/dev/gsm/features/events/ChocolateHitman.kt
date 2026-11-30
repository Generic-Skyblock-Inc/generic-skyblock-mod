package dev.gsm.features.events

import dev.gsm.features.economy.AuctionHelpersLogic

internal object ChocolateHitman {
    data class Status(
        val availableEggs: Int,
        val purchasedSlots: Int,
        val maxSlots: Int,
        val nextSlotMillis: Long?,
        val allSlotsMillis: Long?,
    ) {
        val slotsOnCooldown: Int
            get() = allSlotsMillis?.takeIf { it > 0 }?.let { ((it + SLOT_COOLDOWN_MS - 1) / SLOT_COOLDOWN_MS).toInt() } ?: 0
    }

    sealed interface FillTime {
        data object Full : FillTime
        data class At(val wallMs: Long) : FillTime
        data object AfterHunt : FillTime
    }

    const val SLOT_COOLDOWN_MS = 20 * 60_000L
    private val spawnHours = listOf(7, 14, 21)
    private const val MAX_SPAWNS = 1_000

    private val availableEggs = Regex("""^Available eggs: (\d+)$""")
    private val purchasedSlots = Regex("""^Purchased slots: (\d+)/(\d+)$""")
    private val slotCooldown = Regex("""^Slot cooldown: (.+)$""")
    private val allSlots = Regex("""^All slots in: (.+)$""")

    fun parse(lines: List<String>): Status? {
        val eggs = lines.firstNotNullOfOrNull { availableEggs.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() } ?: return null
        val slots = lines.firstNotNullOfOrNull { purchasedSlots.matchEntire(it) } ?: return null
        val purchased = slots.groupValues[1].toIntOrNull() ?: return null
        val max = slots.groupValues[2].toIntOrNull()?.takeIf { it >= purchased } ?: return null
        return Status(
            availableEggs = eggs,
            purchasedSlots = purchased,
            maxSlots = max,
            nextSlotMillis = lines.firstNotNullOfOrNull { slotCooldown.matchEntire(it)?.groupValues?.get(1) }
                ?.let(AuctionHelpersLogic::durationMillis),
            allSlotsMillis = lines.firstNotNullOfOrNull { allSlots.matchEntire(it)?.groupValues?.get(1) }
                ?.let(AuctionHelpersLogic::durationMillis),
        )
    }

    fun remainingSlotCost(costs: List<Long>, purchased: Int): Long? {
        if (costs.isEmpty() || purchased >= costs.size) return null
        return costs.drop(purchased.coerceAtLeast(0)).sum()
    }

    fun fillTime(status: Status, capturedAt: Long): FillTime {
        var missing = status.purchasedSlots - status.availableEggs
        if (missing <= 0) return FillTime.Full
        val cooling = status.slotsOnCooldown.coerceAtMost(missing)
        var open = missing - cooling
        val firstRecovery = capturedAt + (status.nextSlotMillis ?: ((status.allSlotsMillis ?: 0) - (cooling - 1) * SLOT_COOLDOWN_MS))
        val recoveries = List(cooling) { firstRecovery + it * SLOT_COOLDOWN_MS }
        var recovered = 0
        for (spawn in eggSpawnsAfter(capturedAt).take(MAX_SPAWNS)) {
            if (HoppityLogic.huntYear(spawn) == null) return FillTime.AfterHunt
            while (recovered < recoveries.size && recoveries[recovered] <= spawn) {
                recovered++
                open++
            }
            if (open == 0) continue
            open--
            if (--missing == 0) return FillTime.At(spawn)
        }
        return FillTime.AfterHunt
    }

    fun eggSpawnsAfter(wallMs: Long): Sequence<Long> {
        val firstDay = (wallMs - SkyBlockCalendar.EPOCH_MS).coerceAtLeast(0) / SkyBlockCalendar.DAY_MS
        return generateSequence(firstDay) { it + 1 }
            .flatMap { day -> spawnHours.asSequence().map { hour -> SkyBlockCalendar.EPOCH_MS + day * SkyBlockCalendar.DAY_MS + hour * SkyBlockCalendar.HOUR_MS } }
            .filter { it > wallMs }
    }
}
