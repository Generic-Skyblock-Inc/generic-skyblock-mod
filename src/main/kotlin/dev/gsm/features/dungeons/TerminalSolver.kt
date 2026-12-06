package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerClickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.overlay.ContainerOverlay
import dev.gsm.features.overlay.ContainerOverlays
import dev.gsm.features.overlay.OverlayClick
import dev.gsm.features.overlay.OverlayTarget
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import kotlin.math.abs
import kotlin.math.roundToInt

@GsmFeature
internal object TerminalSolver : Feature(
    "terminal_solvers", "Terminal Solvers", "shows which slots to click", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
), ContainerOverlay {
    private const val CELL_GAP = 2
    private const val CELL_UNIT = 18
    private const val HOVER_TINT = 0x40FFFFFF
    private val clickSound = group("Sounds") { toggle("click_sound", "Correct Click Sound", true) }
    private val completeSound = group("Sounds") { toggle("complete_sound", "Terminal Done Sound", true) }
    private val solvedTerminals = multiSelect(
        "solved_terminals", "Solved Terminals", TerminalType.entries.map(TerminalType::label),
        TerminalType.entries.mapTo(mutableSetOf(), TerminalType::label),
    )
    private val solutionColor = color("solution_color", "Solution Color", ColorUtil.withAlpha(TerminalHintStyle.DEFAULT_COLOR, 0xFF))
    private val orderNumbers = toggle("order_numbers", "Click in Order Numbers", true)
    private val pingQueue = toggle("ping_queue", "Predict Queued Clicks", true)
        .describedAs("updates terminal hints immediately while waiting for server reply")
    private val customGui = group("Custom GUI") { toggle("custom_gui", "Custom Terminal GUI") }
    private val customGuiSize = group("Custom GUI") { slider("custom_gui_size", "GUI Size", 1.5, 1.0..3.0) }
    private val hypixelClickSound by lazy { SoundEvents.NOTE_BLOCK_PLING.value().location() }
    private val target = OverlayTarget()
    private var currentScreen: AbstractContainerScreen<*>? = null
    private var terminal: TerminalHints? = null

    init {
        ContainerOverlays.register(this)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar || !completeSound.value) return@listen
            val player = Minecraft.getInstance().player ?: return@listen
            if (TerminalChat.terminalSolver(event.plain) == player.gameProfile.name()) {
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, volume = 1f, pitch = 1f)
            }
        }
        listen<SoundPlayCheck>(GsmMod.events) { check ->
            if (clickSound.value && terminal != null && check.sound.identifier == hypixelClickSound) check.cancel()
        }
        listen<ClientTickEvent>(GsmMod.events) {
            val screen = it.client.gui.screen() as? AbstractContainerScreen<*>
            val solver = terminalFor(screen)
            if (screen != null && solver != null) solver.hints(screen.chestSlots(), screen.menu.stateId, nowMs())
        }
        listen<ContainerClickEvent>(GsmMod.events) { event ->
            val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return@listen
            if (screen.menu.containerId != event.containerId) return@listen
            val solver = terminalFor(screen) ?: return@listen
            val slots = screen.chestSlots()
            val slotIndex = slots.indexOfFirst { it.index == event.slot }.takeIf { it >= 0 } ?: return@listen
            val now = nowMs()
            solver.hints(slots, screen.menu.stateId, now)
            val delta = if (event.button == 1) -1 else 1
            recordClick(solver, slotIndex, screen.menu.stateId, now, delta)
        }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            val solver = terminalFor(event.screen) ?: return@listen
            val slots = event.screen.chestSlots()
            for (hint in solver.hints(slots, event.screen.menu.stateId, nowMs())) {
                val slot = slots.getOrNull(hint.index)?.takeIf { it.isActive } ?: continue
                event.highlightSlot(slot, hint.color, hint.label, fillAlpha = hint.fillAlpha)
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { onDisable() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*>) {
                if (enabled && customGui.value && terminalTypeFor(screen) != null) bindCustomGui(screen)
            }
        }
    }

    override fun covers(screen: AbstractContainerScreen<*>): Boolean =
        enabled && customGui.value && GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS && target.shows(screen) &&
            terminalFor(screen) != null

    override fun hoveredStack(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): ItemStack? {
        val type = terminalTypeFor(screen) ?: return null
        val index = customGuiLayout(screen, type).slotAt(mouseX, mouseY) ?: return null
        return screen.chestSlots().getOrNull(index)?.takeIf { it.isActive }?.item
    }

    private fun bindCustomGui(screen: AbstractContainerScreen<*>) {
        target.bind(screen)
        ContainerOverlays.captureInput(screen, this, { click -> clickCustomGui(screen, click) }) {}
    }

    override fun draw(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val type = terminalTypeFor(screen) ?: return
        val solver = terminalFor(screen) ?: return
        ContainerOverlays.drawBackdrop(graphics, screen)
        val slots = screen.chestSlots()
        val hints = solver.hints(slots, screen.menu.stateId, nowMs()).associateBy { it.index }
        val layout = customGuiLayout(screen, type)
        val padding = TerminalGridLayout.PADDING
        RoundedBoxes.outlined(
            graphics, layout.x - padding, layout.y - padding, layout.x + layout.width + padding, layout.y + layout.height + padding,
            UiTheme.panel, UiTheme.outline,
        )
        val font = Minecraft.getInstance().font
        for (cell in layout.cells) {
            val slot = slots.getOrNull(cell.slot)?.let(::terminalSlot)
            val view = TerminalCellViews.view(type, slot, hints[cell.slot])
            graphics.fill(cell.x, cell.y, cell.x + cell.size, cell.y + cell.size, view.fill)
            if (cell.contains(mouseX, mouseY)) graphics.fill(cell.x, cell.y, cell.x + cell.size, cell.y + cell.size, HOVER_TINT)
            val label = view.label ?: continue
            graphics.centeredText(font, label, cell.x + cell.size / 2, cell.y + (cell.size - font.lineHeight) / 2 + 1, UiTheme.inkOn(view.fill))
        }
    }

    private fun customGuiLayout(screen: AbstractContainerScreen<*>, type: TerminalType): TerminalGridLayout {
        val top = ContainerOverlays.MARGIN
        val cell = (CELL_UNIT * customGuiSize.value).roundToInt()
        return TerminalGridLayout.centered(TerminalGrid.of(type), 0, top, screen.width, screen.height - top, cell, CELL_GAP)
    }

    private fun clickCustomGui(screen: AbstractContainerScreen<*>, click: OverlayClick) {
        val type = terminalTypeFor(screen) ?: return
        val solver = terminalFor(screen) ?: return
        val index = customGuiLayout(screen, type).slotAt(click.x, click.y) ?: return
        val slots = screen.chestSlots()
        val slot = slots.getOrNull(index)?.takeIf { it.isActive && it.hasItem() } ?: return
        val player = Minecraft.getInstance().player ?: return
        if (screen.menu !== player.containerMenu || !screen.menu.carried.isEmpty) return
        ContainerOverlays.clickSlot(screen, slot.index, click.button)
    }

    private fun recordClick(solver: TerminalHints, index: Int, stateId: Int, now: Long, delta: Int) {
        if (solver.click(index, stateId, now, delta) && clickSound.value) {
            ClientFeedback.playSound(SoundEvents.BLAZE_HURT, volume = 1f, pitch = 1f)
        }
    }

    override fun onDisable() {
        currentScreen = null
        terminal = null
        target.clear()
    }

    private fun terminalTypeFor(screen: AbstractContainerScreen<*>): TerminalType? {
        val menu = screen.menu as? ChestMenu ?: return null
        val type = TerminalType.fromTitle(screen.title.string) ?: return null
        return type.takeIf { it.matchesWindow(menu.rowCount, menu.slots.size, screen.chestSlots().size) }
    }

    private fun terminalFor(screen: AbstractContainerScreen<*>?): TerminalHints? {
        val validScreen = screen?.takeIf { GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS && terminalTypeFor(it) != null }
        if (validScreen !== currentScreen) {
            currentScreen = validScreen
            terminal = validScreen?.title?.string
                ?.takeIf { title -> TerminalType.fromTitle(title)?.label in solvedTerminals.value }
                ?.let { TerminalHints.forTitle(it, TerminalHintStyle(ColorUtil.rgb(solutionColor.value), orderNumbers.value, pingQueue.value)) }
        }
        return terminal
    }
}

internal data class TerminalHintStyle(
    val solutionColor: Int = DEFAULT_COLOR,
    val orderNumbers: Boolean = true,
    val pingQueue: Boolean = false,
) {
    companion object {
        const val DEFAULT_COLOR = 0x72DDB3
    }
}

internal class TerminalHints private constructor(
    val expectedSlots: Int,
    private val allowMultipleClicks: Boolean = false,
    private val solve: (List<TerminalSlot>, TerminalClicks) -> List<Hint>,
) {
    data class Hint(
        val index: Int,
        val color: Int = TerminalHintStyle.DEFAULT_COLOR,
        val label: String? = null,
        val fillAlpha: Int = 0x34,
        val correctClick: Boolean = true,
    )

    private val clicks = TerminalClicks()
    private var hints = emptyList<Hint>()

    fun click(index: Int, stateId: Int, nowMs: Long = 0L, delta: Int = 1): Boolean {
        val hint = hints.firstOrNull { it.index == index } ?: return false
        if (!hint.correctClick) return false
        clicks.click(index, stateId, nowMs, delta, allowMultiple = allowMultipleClicks)
        return true
    }

    fun hints(slots: List<Slot>, stateId: Int, nowMs: Long = 0L): List<Hint> {
        if (slots.size != expectedSlots) {
            hints = emptyList()
            return hints
        }
        clicks.confirm(stateId)
        clicks.expire(nowMs)
        hints = solve(slots.mapNotNull(::terminalSlot), clicks)
        return hints
    }

    companion object {
        private val colorTitle = Regex("""Select all the ([A-Za-z ]+) items!""")
        private val letterTitle = Regex("""What starts with: '([A-Za-z])'\?""")
        private val orderColors = listOf(0x83FF9E, 0x6F829B, 0x7C6D87)

        fun forTitle(title: String, style: TerminalHintStyle = TerminalHintStyle()): TerminalHints? {
            val plain = stripFormatting(title).trim()
            val color = colorTitle.matchEntire(plain)?.groupValues?.get(1)
            val letter = letterTitle.matchEntire(plain)?.groupValues?.get(1)?.single()
            val solution = style.solutionColor
            val queue = style.pingQueue
            return when {
                color != null -> TerminalHints(TerminalType.SELECT.chestSize) { slots, clicks ->
                    val skip = if (queue) clicks.pendingSlots else emptySet()
                    TerminalSolvers.selectColor(slots, color, skip).map { Hint(it, solution) }
                }
                letter != null -> TerminalHints(TerminalType.STARTS_WITH.chestSize) { slots, clicks ->
                    val clicked = if (queue) clicks.effectiveClicked else clicks.clicked
                    TerminalSolvers.startsWith(slots, letter, clicked).map { Hint(it, solution) }
                }
                plain == "Correct all the panes!" -> TerminalHints(TerminalType.PANES.chestSize) { slots, clicks ->
                    val skip = if (queue) clicks.pendingSlots else emptySet()
                    TerminalSolvers.correctPanes(slots, skip).map { Hint(it, solution) }
                }
                plain == "Click the button on time!" -> TerminalHints(TerminalType.MELODY.chestSize) { slots, _ ->
                    TerminalSolvers.melody(slots).mapIndexed { i, index -> Hint(index, 0x83FF9E, correctClick = i > 0) }
                }
                plain == "Click in order!" -> TerminalHints(TerminalType.NUMBERS.chestSize) { slots, clicks ->
                    val skip = if (queue) clicks.pendingSlots else emptySet()
                    TerminalSolvers.clickInOrder(slots, skip).take(3).mapIndexed { i, hint ->
                        val label = hint.order.toString().takeIf { style.orderNumbers }
                        Hint(hint.index, orderColors[i], label, if (i == 0) 0xA0 else 0x28, correctClick = i == 0)
                    }
                }
                plain == "Change all to same color!" -> TerminalHints(TerminalType.RUBIX.chestSize, allowMultipleClicks = true) { slots, clicks ->
                    val deltas = if (queue) clicks.pendingDeltas() else emptyMap()
                    TerminalSolvers.rubix(slots, deltas)?.deltas?.map { (index, delta) ->
                        val label = "${abs(delta)}${if (delta > 0) "L" else "R"}"
                        Hint(index, if (delta > 0) 0x72DDB3 else 0xE7B878, label)
                    }.orEmpty()
                }
                else -> null
            }
        }
    }
}

internal fun terminalSlot(slot: Slot): TerminalSlot? {
    val item = slot.item
    if (item.isEmpty) return null
    return TerminalSlot(slot.index, itemPath(item), item.hoverName.string, item.count, markedByGlint(item))
}

internal fun itemPath(item: ItemStack): String = BuiltInRegistries.ITEM.getKey(item.item).path

private fun markedByGlint(item: ItemStack): Boolean =
    item.hasFoil() && !glintsByDefault(item.item)

private fun glintsByDefault(item: Item): Boolean =
    item == Items.GOLDEN_APPLE || item.components().has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)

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
