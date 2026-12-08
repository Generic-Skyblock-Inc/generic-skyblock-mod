package dev.gsm.features.dungeons

import dev.gsm.util.stripFormatting
import kotlin.math.abs

data class TerminalSlot(
    val index: Int,
    val item: String,
    val name: String = "",
    val count: Int = 1,
    val enchanted: Boolean = false,
)

data class OrderedTerminalSlot(val index: Int, val order: Int)
data class RubixSolution(val target: String, val deltas: Map<Int, Int>)

data class MelodyState(val pointer: Int, val targetColumn: Int, val button: Int) {
    val aligned: Boolean get() = pointer % 9 == targetColumn
}

class TerminalClicks(private val pendingTimeoutMs: Long = PENDING_TIMEOUT_MS) {
    private data class PendingClick(val index: Int, val stateId: Int, val sentAt: Long, val delta: Int)

    private val queue = ArrayDeque<PendingClick>()
    private val confirmed = mutableSetOf<Int>()
    private var lastStateId: Int? = null

    val clicked: Set<Int> get() = confirmed

    val pendingSlots: Set<Int> get() = queue.mapTo(mutableSetOf()) { it.index }

    val effectiveClicked: Set<Int> get() = if (queue.isEmpty()) confirmed else confirmed + pendingSlots

    fun pendingDeltas(): Map<Int, Int> = buildMap {
        for (entry in queue) {
            if (entry.delta != 0) put(entry.index, (get(entry.index) ?: 0) + entry.delta)
        }
    }

    fun click(index: Int, stateId: Int, nowMs: Long = 0L, delta: Int = 1, allowMultiple: Boolean = false) {
        if (!allowMultiple && (index in confirmed || queue.any { it.index == index })) return
        if (lastStateId == null) lastStateId = stateId
        if (!allowMultiple || delta != 0) queue.addLast(PendingClick(index, stateId, nowMs, delta))
    }

    fun confirm(stateId: Int): Boolean {
        val prev = lastStateId
        lastStateId = stateId
        if (queue.isEmpty()) return false
        if (prev != null && prev == stateId) return false
        val steps = if (prev != null) ((stateId - prev) and 0x7FFF).coerceAtLeast(1) else 1
        var changed = false
        var popped = 0
        while (popped < steps && queue.isNotEmpty() && queue.first().stateId != stateId) {
            val entry = queue.removeFirst()
            confirmed += entry.index
            popped++
            changed = true
        }
        return changed
    }

    fun expire(nowMs: Long): Boolean {
        if (nowMs <= 0L || queue.isEmpty()) return false
        return queue.removeAll { it.sentAt > 0L && nowMs - it.sentAt >= pendingTimeoutMs }
    }

    fun clear() {
        queue.clear()
        confirmed.clear()
        lastStateId = null
    }

    companion object {
        const val PENDING_TIMEOUT_MS = 600L
    }
}

object TerminalSolvers {
    internal val rubixColors = listOf("red", "orange", "yellow", "green", "blue")
    private const val MELODY_LAST_ROW = 3
    private const val MELODY_MARKER_ROW = 4
    private val rubixBoard = listOf(12, 13, 14, 21, 22, 23, 30, 31, 32)
    private val rubixBoardSet = rubixBoard.toSet()
    private val rubixPaneItems = rubixColors.mapTo(mutableSetOf()) { "${it}_stained_glass_pane" }
    private val melodyButtons = setOf("lime_terracotta", "red_terracotta")
    internal val colors = listOf(
        "light_gray", "light_blue", "gray", "white", "black", "red", "orange", "yellow", "lime", "green",
        "cyan", "blue", "purple", "magenta", "pink", "brown",
    )
    private val aliases = mapOf(
        "silver" to "light_gray",
        "ink_sac" to "black",
        "bone_meal" to "white",
        "lapis_lazuli" to "blue",
        "cocoa_beans" to "brown",
    )

    private val coloredItems = buildMap {
        for (color in colors) {
            for (kind in listOf("dye", "wool", "stained_glass", "terracotta")) put("${color}_$kind", color)
        }
        putAll(aliases.filterKeys { it != "silver" })
    }

    internal fun itemsOfColor(color: String): List<String> = coloredItems.filterValues { it == color }.keys.toList()

    fun clickInOrder(slots: List<TerminalSlot>, skip: Set<Int> = emptySet()): List<OrderedTerminalSlot> {
        if (slots.any { it.item == "red_stained_glass_pane" && (it.index / 9 !in 1..2 || it.index % 9 !in 1..7) }) return emptyList()
        return slots.filter {
            it.index / 9 in 1..2 && it.index % 9 in 1..7 &&
                it.item == "red_stained_glass_pane" && it.count in 1..14 && !it.enchanted && it.index !in skip
        }.sortedBy(TerminalSlot::count).map { OrderedTerminalSlot(it.index, it.count) }
    }

    fun correctPanes(slots: List<TerminalSlot>, skip: Set<Int> = emptySet()): List<Int> {
        if (slots.any { it.item == "red_stained_glass_pane" && (it.index / 9 !in 1..3 || it.index % 9 !in 2..6) }) return emptyList()
        return slots.filter {
            it.index / 9 in 1..3 && it.index % 9 in 2..6 && it.item == "red_stained_glass_pane" && it.index !in skip
        }.map(TerminalSlot::index)
    }

    fun selectColor(slots: List<TerminalSlot>, color: String, skip: Set<Int> = emptySet()): List<Int> {
        val requested = color.lowercase().trim().replace(' ', '_').let { aliases[it] ?: it }
        if (requested !in colors) return emptyList()
        return slots.filter {
            it.index / 9 in 1..4 && it.index % 9 in 1..7 && !it.enchanted && it.index !in skip && coloredItems[it.item] == requested
        }.map(TerminalSlot::index)
    }

    fun startsWith(slots: List<TerminalSlot>, letter: Char, clicked: Set<Int>): List<Int> =
        slots.filter {
            it.index / 9 in 1..3 && it.index % 9 in 1..7 &&
                it.item != "black_stained_glass_pane" &&
                !it.enchanted && it.index !in clicked &&
                stripFormatting(it.name).trimStart().startsWith(letter, ignoreCase = true)
        }.map(TerminalSlot::index)

    fun rubix(slots: List<TerminalSlot>, pendingDeltas: Map<Int, Int> = emptyMap()): RubixSolution? {
        if (slots.any { it.index !in rubixBoardSet && it.item in rubixPaneItems }) return null
        val board = slots.associateBy(TerminalSlot::index)
        val size = rubixColors.size
        val tiles = rubixBoard.map { index ->
            val slot = board[index] ?: return null
            val rawColor = rubixColors.indexOfFirst { slot.item == "${it}_stained_glass_pane" }
            if (rawColor < 0) return null
            val adjusted = Math.floorMod(rawColor + (pendingDeltas[index] ?: 0), size)
            index to adjusted
        }
        fun delta(from: Int, to: Int): Int {
            val forward = Math.floorMod(to - from, size)
            return if (forward <= size / 2) forward else forward - size
        }
        val target = rubixColors.indices.minBy { to -> tiles.sumOf { (_, from) -> abs(delta(from, to)) } }
        val deltas = buildMap {
            for ((index, from) in tiles) {
                val clicks = delta(from, target)
                if (clicks != 0) put(index, clicks)
            }
        }
        return RubixSolution(rubixColors[target], deltas)
    }

    fun melody(slots: List<TerminalSlot>): List<Int> {
        val state = melodyState(slots) ?: return emptyList()
        return if (state.aligned) listOf(state.pointer, state.button) else listOf(state.pointer)
    }

    fun melodyState(slots: List<TerminalSlot>): MelodyState? {
        if (slots.any { it.item in melodyButtons && (it.index % 9 != 7 || it.index / 9 !in 1..MELODY_LAST_ROW) }) return null
        if (slots.any { it.item == "lime_stained_glass_pane" && (it.index / 9 !in 1..MELODY_LAST_ROW || it.index % 9 !in 1..5) }) return null
        if (slots.any { it.item == "magenta_stained_glass_pane" && (it.index / 9 != 0 && it.index / 9 != MELODY_MARKER_ROW || it.index % 9 !in 1..5) }) return null
        val targetColumn = slots.asSequence().filter {
            (it.index / 9 == 0 || it.index / 9 == MELODY_MARKER_ROW) && it.index % 9 in 1..5 && it.item == "magenta_stained_glass_pane"
        }.map { it.index % 9 }.distinct().singleOrNull() ?: return null
        val button = slots.filter {
            it.index / 9 in 1..MELODY_LAST_ROW && it.index % 9 == 7 && it.item == "lime_terracotta"
        }.singleOrNull() ?: return null
        val marker = slots.singleOrNull {
            it.index / 9 == button.index / 9 && it.index % 9 in 1..5 && it.item == "lime_stained_glass_pane"
        } ?: return null
        return MelodyState(marker.index, targetColumn, button.index)
    }
}
