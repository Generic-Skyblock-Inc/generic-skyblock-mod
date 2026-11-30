package dev.gsm.features.dungeons.run

import dev.gsm.util.formatDuration

internal class RoomSplitLog {
    data class Split(val room: String, val firstEnteredMs: Long, val spentMs: Long)

    private class Visit(val room: String, val enteredMs: Long)

    private val splits = linkedMapOf<String, Split>()
    private var current: Visit? = null

    val currentRoom: String? get() = current?.room

    fun observe(room: String?, runMs: Long) {
        if (room == current?.room) return
        close(runMs)
        current = room?.let { Visit(it, runMs) }
    }

    fun currentSpentMs(runMs: Long): Long? = current?.let { runMs - it.enteredMs }

    fun finish(runMs: Long): List<Split> {
        close(runMs)
        return splits.values.toList()
    }

    fun clear() {
        splits.clear()
        current = null
    }

    private fun close(runMs: Long) {
        val visit = current ?: return
        current = null
        val spent = (runMs - visit.enteredMs).coerceAtLeast(0)
        splits[visit.room] = splits[visit.room]?.let { it.copy(spentMs = it.spentMs + spent) }
            ?: Split(visit.room, visit.enteredMs, spent)
    }

    companion object {
        fun format(split: Split): String =
            "${split.room.lowercase()}: entered ${formatDuration(split.firstEnteredMs)}, ${split.spentMs / 1000}s"
    }
}
