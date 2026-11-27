package dev.gsm.features.general

import kotlin.math.abs

internal data class InventoryCount(val name: String, val amount: Int)

internal data class InventoryChange(val key: String, val name: String, val delta: Int)

internal object InventoryDiff {
    fun count(items: Iterable<Pair<String, InventoryCount>>): Map<String, InventoryCount> {
        val totals = LinkedHashMap<String, InventoryCount>()
        for ((key, item) in items) {
            if (item.amount <= 0) continue
            val previous = totals[key]
            totals[key] = if (previous == null) item else InventoryCount(item.name, previous.amount + item.amount)
        }
        return totals
    }

    fun diff(previous: Map<String, InventoryCount>, current: Map<String, InventoryCount>): List<InventoryChange> =
        (previous.keys + current.keys).mapNotNull { key ->
            val before = previous[key]
            val after = current[key]
            val name = after?.name ?: before?.name ?: return@mapNotNull null
            val delta = (after?.amount ?: 0) - (before?.amount ?: 0)
            if (delta == 0) null else InventoryChange(key, name, delta)
        }
}

internal class ItemPickupHistory {
    enum class Direction { GAINED, LOST }

    data class Entry(val key: String, val name: String, val direction: Direction, val amount: Int, val updatedAt: Long)

    data class Visible(val entry: Entry, val opacity: Float)

    private data class EntryKey(val key: String, val direction: Direction)

    private val entries = LinkedHashMap<EntryKey, Entry>()

    fun record(changes: List<InventoryChange>, now: Long, lifetimeMs: Long) {
        prune(now, lifetimeMs)
        for (change in changes) {
            val direction = if (change.delta > 0) Direction.GAINED else Direction.LOST
            val id = EntryKey(change.key, direction)
            val amount = abs(change.delta)
            val merged = entries.remove(id)?.let { it.amount + amount } ?: amount
            entries[id] = Entry(change.key, change.name, direction, merged, now)
        }
    }

    fun visible(now: Long, lifetimeMs: Long, fadeMs: Long, maxLines: Int): List<Visible> {
        prune(now, lifetimeMs)
        return entries.values.reversed().take(maxLines.coerceAtLeast(0)).map { entry ->
            val remaining = lifetimeMs - (now - entry.updatedAt)
            val opacity = if (fadeMs <= 0 || remaining >= fadeMs) 1f else (remaining.toFloat() / fadeMs).coerceIn(0f, 1f)
            Visible(entry, opacity)
        }
    }

    fun clear() = entries.clear()

    private fun prune(now: Long, lifetimeMs: Long) {
        entries.values.removeIf { now - it.updatedAt >= lifetimeMs }
    }
}
