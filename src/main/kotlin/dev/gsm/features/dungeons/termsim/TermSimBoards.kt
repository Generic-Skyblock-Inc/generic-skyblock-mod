package dev.gsm.features.dungeons.termsim

import dev.gsm.features.dungeons.TerminalGrid
import dev.gsm.features.dungeons.TerminalSlot
import dev.gsm.features.dungeons.TerminalSolvers
import dev.gsm.features.dungeons.TerminalType
import dev.gsm.features.overlay.OverlayButton
import kotlin.random.Random

internal enum class TermSimClick { CORRECT, WRONG, IGNORED, SOLVED }

internal data class TermSimItem(val path: String, val name: String)

internal abstract class TermSimBoard(val type: TerminalType, val title: String) {
    private val board = sortedMapOf<Int, TerminalSlot>()
    val cells: List<Int> = gridCells(type)
    val slots: List<TerminalSlot> get() = board.values.toList()

    abstract val solved: Boolean

    abstract fun click(index: Int, button: OverlayButton): TermSimClick

    open fun tick() {}

    fun slot(index: Int): TerminalSlot? = board[index]

    protected fun put(slot: TerminalSlot) {
        board[slot.index] = slot
    }

    protected fun pane(index: Int, color: String, count: Int = 1) = TerminalSlot(index, "${color}_stained_glass_pane", count = count)

    companion object {
        fun gridCells(type: TerminalType): List<Int> {
            val grid = TerminalGrid.of(type)
            return (0 until grid.rows).flatMap { row -> (0 until grid.columns).map { column -> grid.slot(row, column) } }
        }
    }
}

internal object TermSimBoards {
    fun create(type: TerminalType, random: Random, items: List<TermSimItem>): TermSimBoard = when (type) {
        TerminalType.PANES -> PanesBoard(random)
        TerminalType.RUBIX -> RubixBoard(random)
        TerminalType.NUMBERS -> NumbersBoard(random)
        TerminalType.STARTS_WITH -> StartsWithBoard(random, items)
        TerminalType.SELECT -> SelectAllBoard(random)
        TerminalType.MELODY -> MelodyBoard(random)
    }
}

internal class PanesBoard(random: Random) : TermSimBoard(TerminalType.PANES, "Correct all the panes!") {
    init {
        val lit = cells.filter { random.nextDouble() < LIT_CHANCE }.toMutableSet()
        if (lit.size == cells.size) lit -= cells.random(random)
        for (index in cells) put(pane(index, if (index in lit) LIT else UNLIT))
    }

    override val solved: Boolean get() = TerminalSolvers.correctPanes(slots).isEmpty()

    override fun click(index: Int, button: OverlayButton): TermSimClick {
        if (slot(index) == null) return TermSimClick.IGNORED
        val correct = index in TerminalSolvers.correctPanes(slots)
        put(pane(index, if (correct) LIT else UNLIT))
        return if (correct) TermSimClick.CORRECT else TermSimClick.WRONG
    }

    private companion object {
        const val LIT_CHANCE = 0.25
        const val LIT = "lime"
        const val UNLIT = "red"
    }
}

internal class NumbersBoard(random: Random) : TermSimBoard(TerminalType.NUMBERS, "Click in order!") {
    init {
        val numbers = (1..cells.size).shuffled(random)
        cells.forEachIndexed { position, index -> put(pane(index, "red", numbers[position])) }
    }

    override val solved: Boolean get() = TerminalSolvers.clickInOrder(slots).isEmpty()

    override fun click(index: Int, button: OverlayButton): TermSimClick {
        val slot = slot(index) ?: return TermSimClick.IGNORED
        if (TerminalSolvers.clickInOrder(slots).firstOrNull()?.index != index) {
            return if (slot.item == "red_stained_glass_pane") TermSimClick.WRONG else TermSimClick.IGNORED
        }
        put(pane(index, "lime", slot.count))
        return TermSimClick.CORRECT
    }
}

internal class RubixBoard(random: Random) : TermSimBoard(TerminalType.RUBIX, "Change all to same color!") {
    private val colors = TerminalSolvers.rubixColors

    init {
        do {
            for (index in cells) put(pane(index, colors.random(random)))
        } while (solved)
    }

    override val solved: Boolean get() = TerminalSolvers.rubix(slots)?.deltas?.isEmpty() ?: true

    override fun click(index: Int, button: OverlayButton): TermSimClick {
        val slot = slot(index) ?: return TermSimClick.IGNORED
        val current = colors.indexOfFirst { slot.item == "${it}_stained_glass_pane" }
        if (current < 0) return TermSimClick.IGNORED
        val delta = TerminalSolvers.rubix(slots)?.deltas?.get(index)
        val forward = button != OverlayButton.RIGHT
        val step = if (forward) 1 else -1
        put(pane(index, colors[Math.floorMod(current + step, colors.size)]))
        return if (delta != null && (delta > 0) == forward) TermSimClick.CORRECT else TermSimClick.WRONG
    }
}

internal class SelectAllBoard private constructor(random: Random, private val color: String) :
    TermSimBoard(TerminalType.SELECT, "Select all the ${titleName(color)} items!") {
    constructor(random: Random) : this(random, TerminalSolvers.colors.random(random))

    private val requested = titleName(color)

    init {
        val others = TerminalSolvers.colors - color
        val guaranteed = cells.random(random)
        for (index in cells) {
            val matching = index == guaranteed || random.nextDouble() < MATCH_CHANCE
            val itemColor = if (matching) color else others.random(random)
            put(TerminalSlot(index, TerminalSolvers.itemsOfColor(itemColor).random(random)))
        }
    }

    override val solved: Boolean get() = TerminalSolvers.selectColor(slots, requested).isEmpty()

    override fun click(index: Int, button: OverlayButton): TermSimClick {
        val slot = slot(index) ?: return TermSimClick.IGNORED
        if (index !in TerminalSolvers.selectColor(slots, requested)) return TermSimClick.WRONG
        put(slot.copy(enchanted = true))
        return TermSimClick.CORRECT
    }

    private companion object {
        const val MATCH_CHANCE = 0.25

        fun titleName(color: String): String = color.replace("light_gray", "silver").replace('_', ' ').uppercase()
    }
}

internal class StartsWithBoard(random: Random, items: List<TermSimItem>) :
    TermSimBoard(TerminalType.STARTS_WITH, "What starts with: '${pickLetter(random, items)}'?") {
    private val letter = title.substringAfter('\'').first()
    private val clicked = mutableSetOf<Int>()

    init {
        val matching = items.filter { it.name.startsWith(letter, ignoreCase = true) }
        val others = items - matching.toSet()
        val guaranteed = cells.random(random)
        for (index in cells) {
            val useMatch = index == guaranteed || others.isEmpty() || random.nextDouble() < MATCH_CHANCE
            val item = if (useMatch) matching.random(random) else others.random(random)
            put(TerminalSlot(index, item.path, item.name))
        }
    }

    override val solved: Boolean get() = TerminalSolvers.startsWith(slots, letter, clicked).isEmpty()

    override fun click(index: Int, button: OverlayButton): TermSimClick {
        val slot = slot(index) ?: return TermSimClick.IGNORED
        if (index !in TerminalSolvers.startsWith(slots, letter, clicked)) return TermSimClick.WRONG
        clicked += index
        put(slot.copy(enchanted = true))
        return TermSimClick.CORRECT
    }

    private companion object {
        const val MATCH_CHANCE = 0.3
        val letters = "ABCDGMNRSTW".toList()

        fun pickLetter(random: Random, items: List<TermSimItem>): Char {
            val available = letters.filter { letter -> items.any { it.name.startsWith(letter, ignoreCase = true) } }
            require(available.isNotEmpty()) { "no items start with a terminal letter" }
            return available.random(random)
        }
    }
}

internal class MelodyBoard(private val random: Random) : TermSimBoard(TerminalType.MELODY, "Click the button on time!") {
    private var row = FIRST_ROW
    private var target = randomColumn()
    private var marker = FIRST_COLUMN
    private var direction = 1
    private var ticks = 0

    init {
        redraw()
    }

    override val solved: Boolean get() = row > LAST_ROW

    override fun tick() {
        if (solved || ++ticks % STEP_TICKS != 0) return
        if (marker + direction !in FIRST_COLUMN..LAST_COLUMN) direction = -direction
        marker += direction
        redraw()
    }

    override fun click(index: Int, button: OverlayButton): TermSimClick {
        if (solved || index != row * WIDTH + BUTTON_COLUMN) return TermSimClick.IGNORED
        if (TerminalSolvers.melody(slots).lastOrNull() != index) return TermSimClick.WRONG
        row++
        target = randomColumn()
        marker = FIRST_COLUMN
        direction = 1
        ticks = 0
        redraw()
        return TermSimClick.CORRECT
    }

    private fun randomColumn() = random.nextInt(FIRST_COLUMN, LAST_COLUMN + 1)

    private fun redraw() {
        for (index in cells) put(cellAt(index / WIDTH, index % WIDTH, index))
    }

    private fun cellAt(cellRow: Int, column: Int, index: Int): TerminalSlot {
        val active = cellRow == row
        return when {
            cellRow == 0 || cellRow == MARKER_ROW -> pane(index, if (column == target) "magenta" else "black")
            column == BUTTON_COLUMN -> TerminalSlot(index, if (active) "lime_terracotta" else "red_terracotta")
            column !in FIRST_COLUMN..LAST_COLUMN -> pane(index, "black")
            !active -> pane(index, "white")
            column == marker -> pane(index, "lime")
            else -> pane(index, "red")
        }
    }

    internal companion object {
        const val STEP_TICKS = 10
        const val FIRST_ROW = 1
        const val LAST_ROW = 3
        const val MARKER_ROW = 4
        const val FIRST_COLUMN = 1
        const val LAST_COLUMN = 5
        const val BUTTON_COLUMN = 7
        const val WIDTH = 9
    }
}
