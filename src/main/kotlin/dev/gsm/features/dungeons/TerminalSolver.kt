package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import kotlin.math.abs

internal object TerminalSolver : Feature(
    "terminal_solvers", "Terminal Solvers", "shows which slots to click", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
) {
    private var currentScreen: AbstractContainerScreen<*>? = null
    private var terminal: TerminalHints? = null

    init {
        listen<ClientTickEvent>(GsmMod.events) {
            val screen = it.client.gui.screen() as? AbstractContainerScreen<*>
            val solver = terminalFor(screen)
            if (screen != null && solver != null) solver.hints(screen.chestSlots())
        }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            val solver = terminalFor(event.screen) ?: return@listen
            val slots = event.screen.chestSlots()
            for (hint in solver.hints(slots)) {
                event.highlightSlot(slots[hint.index], hint.color, hint.label, fillAlpha = hint.fillAlpha)
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { onDisable() }
    }

    override fun onDisable() {
        currentScreen = null
        terminal = null
    }

    private fun terminalFor(screen: AbstractContainerScreen<*>?): TerminalHints? {
        if (screen !== currentScreen) {
            currentScreen = screen
            terminal = screen?.title?.string?.let(TerminalHints::forTitle)
        }
        return terminal
    }
}

internal class TerminalHints private constructor(private val solve: (List<TerminalSlot>) -> List<Hint>) {
    data class Hint(val index: Int, val color: Int = 0x72DDB3, val label: String? = null, val fillAlpha: Int = 0x34)

    private val board = DungeonBoardRevision()
    private var hints = emptyList<Hint>()

    fun hints(slots: List<Slot>): List<Hint> {
        if (board.update(slots)) {
            hints = solve(slots.mapNotNull { slot ->
                val item = slot.item
                if (item.isEmpty) null else TerminalSlot(
                    slot.index, itemPath(item), item.hoverName.string, item.count, item.hasFoil(),
                )
            })
        }
        return hints
    }

    companion object {
        private val colorTitle = Regex("""Select all the ([A-Za-z ]+) items!""")
        private val letterTitle = Regex("""What starts with: '([A-Za-z])'\?""")
        private val orderColors = listOf(0x83FF9E, 0x6F829B, 0x7C6D87)

        fun forTitle(title: String): TerminalHints? {
            val color = colorTitle.matchEntire(title)?.groupValues?.get(1)
            val letter = letterTitle.matchEntire(title)?.groupValues?.get(1)?.single()
            return when {
                color != null -> TerminalHints { slots -> TerminalSolvers.selectColor(slots, color).map { Hint(it) } }
                letter != null -> TerminalHints { slots -> TerminalSolvers.startsWith(slots, letter).map { Hint(it) } }
                title == "Correct all the panes!" -> TerminalHints { slots -> TerminalSolvers.correctPanes(slots).map { Hint(it) } }
                title == "Click the button on time!" -> TerminalHints { slots ->
                    TerminalSolvers.melody(slots).map { Hint(it, 0x83FF9E) }
                }
                title == "Click in order!" -> TerminalHints { slots ->
                    TerminalSolvers.clickInOrder(slots).take(3).mapIndexed { i, hint ->
                        Hint(hint.index, orderColors[i], hint.order.toString(), if (i == 0) 0xA0 else 0x28)
                    }
                }
                title == "Change all to same color!" -> TerminalHints { slots ->
                    TerminalSolvers.rubix(slots)?.deltas?.map { (index, delta) ->
                        val label = "${abs(delta)}${if (delta > 0) "L" else "R"}"
                        Hint(index, if (delta > 0) 0x72DDB3 else 0xE7B878, label)
                    }.orEmpty()
                }
                else -> null
            }
        }
    }
}

internal fun itemPath(item: ItemStack): String = BuiltInRegistries.ITEM.getKey(item.item).path

internal class DungeonBoardRevision {
    private var items = emptyArray<ItemStack>()

    fun update(slots: List<Slot>): Boolean {
        if (items.size != slots.size) {
            items = Array(slots.size) { slots[it].item.copy() }
            return true
        }
        var changed = false
        for (index in slots.indices) {
            val item = slots[index].item
            if (!ItemStack.matches(items[index], item)) {
                items[index] = item.copy()
                changed = true
            }
        }
        return changed
    }
}

internal class DungeonSlotAnalysis<T>(private val analyze: (ItemStack) -> T) {
    private data class Entry<T>(val item: ItemStack, val result: T)

    private val entries = mutableMapOf<Int, Entry<T>>()

    fun forSlot(slot: Slot): T {
        val item = slot.item
        val entry = entries[slot.index]
        if (entry != null && ItemStack.matches(entry.item, item)) return entry.result
        return analyze(item).also { entries[slot.index] = Entry(item.copy(), it) }
    }

    fun clear() = entries.clear()
}
