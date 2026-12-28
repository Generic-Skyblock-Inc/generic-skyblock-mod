package dev.gsm.features.mining

import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.hud.Reminder
import dev.gsm.features.hud.ReminderParsers
import dev.gsm.features.mining.MiningSuiteLogic.ForgeSlot
import dev.gsm.features.mining.MiningSuiteLogic.ForgeStatus
import dev.gsm.util.cleanText
import kotlin.math.abs

internal enum class ForgeReminderAction(val label: String) {
    WARP("Warp to Forge"),
    CALL_FRED("Call Fred"),
    BOTH("Both"),
    ;

    companion object {
        fun fromLabel(label: String): ForgeReminderAction =
            entries.firstOrNull { it.label == label } ?: WARP
    }
}

internal object ForgeLogic {
    data class ActionButton(val label: String, val command: String, val hover: String)

    private const val FORGE_LABEL_PREFIX = "forge ready: "
    private const val TAB_SLOT_PREFIX = "forge:slot:"
    private const val TAB_SYNC_TOLERANCE_MS = 90_000L
    private const val MINUTE_MS = 60_000L

    private val warpButton = ActionButton("click to warp", "/warp forge", "warp to the forge")
    private val callFredButton = ActionButton("click to call fred", "/call fred", "call fred")

    fun isBusy(island: SkyBlockIsland, dungeonFinished: Boolean): Boolean = when (island) {
        SkyBlockIsland.CATACOMBS -> !dungeonFinished
        SkyBlockIsland.MINESHAFT,
        SkyBlockIsland.KUUDRA,
        SkyBlockIsland.DARK_AUCTION,
        SkyBlockIsland.RIFT,
        SkyBlockIsland.CRITTER_SAFARI -> true
        else -> false
    }

    fun itemName(reminder: Reminder): String = reminder.label.removePrefix(FORGE_LABEL_PREFIX).trim()

    fun formatReadyItems(items: List<String>): String =
        items.groupingBy { it }.eachCount().entries.joinToString(", ") { (name, count) -> "${count}x $name" }

    fun buttons(action: ForgeReminderAction): List<ActionButton> = when (action) {
        ForgeReminderAction.WARP -> listOf(warpButton)
        ForgeReminderAction.CALL_FRED -> listOf(callFredButton)
        ForgeReminderAction.BOTH -> listOf(warpButton, callFredButton)
    }

    fun hasForgeSection(lines: List<String>): Boolean {
        val cleaned = lines.map(::cleanText)
        val header = cleaned.indexOfFirst { it.equals("Forges:", ignoreCase = true) }
        if (header < 0) return false
        val next = cleaned.getOrNull(header + 1) ?: return false
        return MiningSuiteLogic.forgeRow.matches(next)
    }

    fun countsMinutes(remaining: String): Boolean =
        ReminderParsers.durationPrecision(remaining)?.let { it <= MINUTE_MS } == true

    fun syncTabSlots(existing: List<Reminder>, tabSlots: List<ForgeSlot>, now: Long): List<Reminder> {
        val pool = existing.toMutableList()
        val usedIds = HashSet<String>()
        val result = ArrayList<Reminder>(tabSlots.size)
        for (slot in tabSlots) {
            val label = ReminderParsers.forgeReadyLabel(slot.item)
            val defaultId = "$TAB_SLOT_PREFIX${slot.number}"
            val finish = when (val status = slot.status) {
                ForgeStatus.Ready -> now..now
                is ForgeStatus.Running -> finishWindow(status.remaining, now) ?: continue
            }
            val matchedIndex = findBestMatch(pool, defaultId, label, slot.status is ForgeStatus.Ready, finish.last, now)
            val matched = if (matchedIndex >= 0) pool.removeAt(matchedIndex) else null
            val id = matched?.id?.takeIf { it !in usedIds } ?: defaultId
            usedIds += id
            val dueAt = when (slot.status) {
                ForgeStatus.Ready -> matched?.dueAt?.takeIf { it <= now } ?: now
                is ForgeStatus.Running -> matched?.dueAt?.takeIf {
                    it > now && it > finish.first - TAB_SYNC_TOLERANCE_MS && it < finish.last + TAB_SYNC_TOLERANCE_MS
                } ?: finish.last
            }
            result += Reminder(id, label, dueAt)
        }
        return result
    }

    private fun finishWindow(remaining: String, now: Long): LongRange? {
        val earliest = ReminderParsers.duration(remaining)?.let { ReminderParsers.deadlineAfter(now, it) } ?: return null
        val latest = ReminderParsers.durationPrecision(remaining)?.let { ReminderParsers.deadlineAfter(earliest, it) } ?: return null
        return earliest..latest
    }

    private fun findBestMatch(
        pool: List<Reminder>,
        defaultId: String,
        label: String,
        ready: Boolean,
        estimated: Long,
        now: Long,
    ): Int {
        val exactId = pool.indexOfFirst { it.id == defaultId && it.label == label }
        if (exactId >= 0) return exactId
        var bestIndex = -1
        var bestScore = Long.MAX_VALUE
        for (index in pool.indices) {
            val candidate = pool[index]
            if (candidate.label != label) continue
            val candidateReady = candidate.dueAt <= now
            val score = if (ready) {
                if (candidateReady) 0L else abs(candidate.dueAt - now) + 1L
            } else {
                if (!candidateReady) abs(candidate.dueAt - estimated) else Long.MAX_VALUE / 2
            }
            if (score < bestScore) {
                bestScore = score
                bestIndex = index
            }
        }
        return bestIndex
    }

    class ReminderTimer {
        private var lastSentAt: Long? = null
        private var lastReadyCount = 0

        fun dueToAnnounce(dueItems: List<String>, now: Long, delayMs: Long, busy: Boolean): List<String>? {
            if (dueItems.isEmpty()) {
                reset()
                return null
            }
            if (busy) return null
            val last = lastSentAt
            val newlyFinished = dueItems.size > lastReadyCount
            val cooldownElapsed = last == null || now - last >= delayMs
            if (!newlyFinished && !cooldownElapsed) {
                lastReadyCount = minOf(lastReadyCount, dueItems.size)
                return null
            }
            lastSentAt = now
            lastReadyCount = dueItems.size
            return dueItems
        }

        fun reset() {
            lastSentAt = null
            lastReadyCount = 0
        }
    }
}
