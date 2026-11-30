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

class TerminalClicks {
    private val pending = mutableMapOf<Int, Int>()
    private val confirmed = mutableSetOf<Int>()

    val clicked: Set<Int> get() = confirmed

    fun click(index: Int, stateId: Int) {
        if (index !in confirmed) pending.putIfAbsent(index, stateId)
    }

    fun confirm(stateId: Int): Boolean {
        val answered = pending.filterValues { it != stateId }.keys
        if (answered.isEmpty()) return false
        pending.keys -= answered
        confirmed += answered
        return true
    }
}

object TerminalSolvers {
    internal val rubixColors = listOf("red", "orange", "yellow", "green", "blue")
    private val rubixBoard = listOf(12, 13, 14, 21, 22, 23, 30, 31, 32)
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

    fun clickInOrder(slots: List<TerminalSlot>): List<OrderedTerminalSlot> =
        slots.filter { it.item == "red_stained_glass_pane" && it.count in 1..14 && !it.enchanted }
            .sortedBy(TerminalSlot::count)
            .map { OrderedTerminalSlot(it.index, it.count) }

    fun correctPanes(slots: List<TerminalSlot>): List<Int> =
        slots.filter { it.item == "red_stained_glass_pane" }.map(TerminalSlot::index)

    fun selectColor(slots: List<TerminalSlot>, color: String): List<Int> {
        val requested = color.lowercase().trim().replace(' ', '_').let { aliases[it] ?: it }
        if (requested !in colors) return emptyList()
        return slots.filter {
            it.index / 9 in 1..4 && it.index % 9 in 1..7 && !it.enchanted && coloredItems[it.item] == requested
        }.map(TerminalSlot::index)
    }

    fun startsWith(slots: List<TerminalSlot>, letter: Char, clicked: Set<Int>): List<Int> =
        slots.filter {
            !it.enchanted && it.index !in clicked && stripFormatting(it.name).trimStart().startsWith(letter, ignoreCase = true)
        }.map(TerminalSlot::index)

    fun rubix(slots: List<TerminalSlot>): RubixSolution? {
        val board = slots.associateBy(TerminalSlot::index)
        val tiles = rubixBoard.map { index ->
            val slot = board[index] ?: return null
            val color = rubixColors.indexOfFirst { slot.item == "${it}_stained_glass_pane" }
            if (color < 0) return null
            index to color
        }
        val size = rubixColors.size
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
        val targetColumn = slots.asSequence().filter {
            (it.index / 9 == 0 || it.index / 9 == 5) && it.index % 9 in 1..5 && it.item == "magenta_stained_glass_pane"
        }.map { it.index % 9 }.distinct().singleOrNull() ?: return emptyList()
        val button = slots.filter {
            it.index / 9 in 1..4 && it.index % 9 == 7 && it.item == "lime_terracotta"
        }.singleOrNull() ?: return emptyList()
        val marker = slots.singleOrNull {
            it.index / 9 == button.index / 9 && it.index % 9 in 1..5 && it.item == "lime_stained_glass_pane"
        } ?: return emptyList()
        return if (targetColumn == marker.index % 9) listOf(marker.index, button.index) else listOf(marker.index)
    }
}
