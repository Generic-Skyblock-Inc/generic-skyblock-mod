package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.overlay.ContainerOverlay
import dev.gsm.features.overlay.ContainerOverlays
import dev.gsm.features.overlay.OverlayClick
import dev.gsm.features.overlay.OverlayTarget
import dev.gsm.mixin.AbstractContainerScreenAccess
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import kotlin.math.abs
import kotlin.math.roundToInt

internal object TerminalSolver : Feature(
    "terminal_solvers", "Terminal Solvers", "shows which slots to click", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS),
), ContainerOverlay {
    private const val CELL_GAP = 2
    private const val CELL_UNIT = 18
    private const val HOVER_TINT = 0x40FFFFFF
    private val clickSound = group("sounds") { toggle("click_sound", "correct click sound", true) }
    private val completeSound = group("sounds") { toggle("complete_sound", "terminal done sound", true) }
    private val solvedTerminals = multiSelect(
        "solved_terminals", "solved terminals", TerminalType.entries.map(TerminalType::label),
        TerminalType.entries.mapTo(mutableSetOf(), TerminalType::label),
    )
    private val solutionColor = color("solution_color", "solution color", ColorUtil.withAlpha(TerminalHintStyle.DEFAULT_COLOR, 0xFF))
    private val orderNumbers = toggle("order_numbers", "click in order numbers", true)
    private val blockWrongClicks = toggle("block_wrong_clicks", "block wrong clicks")
        .describedAs("hold shift to click anyway")
    private val finalClickDelay = slider("final_click_delay", "final click delay ms", 0.0, 0.0..600.0)
        .describedAs("blocks the last click right after opening")
    private val customGui = group("custom gui") { toggle("custom_gui", "custom terminal gui") }
    private val customGuiSize = group("custom gui") { slider("custom_gui_size", "gui size", 1.5, 1.0..3.0) }
    private val hypixelClickSound by lazy { SoundEvents.NOTE_BLOCK_PLING.value().location() }
    private val target = OverlayTarget()
    private var currentScreen: AbstractContainerScreen<*>? = null
    private var terminal: TerminalHints? = null
    private var openedAt = 0L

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
            if (screen != null && solver != null) solver.hints(screen.chestSlots(), screen.menu.stateId)
        }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            val solver = terminalFor(event.screen) ?: return@listen
            val slots = event.screen.chestSlots()
            for (hint in solver.hints(slots, event.screen.menu.stateId)) {
                event.highlightSlot(slots[hint.index], hint.color, hint.label, fillAlpha = hint.fillAlpha)
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { onDisable() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*>) {
                if (enabled && customGui.value && TerminalType.fromTitle(screen.title.string) != null) bindCustomGui(screen)
                ScreenMouseEvents.allowMouseClick(screen).register { _, click ->
                    !enabled || allowsVanillaClick(screen, click.hasShiftDown())
                }
                ScreenMouseEvents.beforeMouseClick(screen).register { _, _ -> if (enabled) recordVanillaClick(screen) }
            }
        }
    }

    override fun covers(screen: AbstractContainerScreen<*>): Boolean =
        enabled && customGui.value && GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS && target.shows(screen) &&
            terminalFor(screen) != null

    private fun bindCustomGui(screen: AbstractContainerScreen<*>) {
        target.bind(screen)
        ContainerOverlays.captureInput(screen, this, { click -> clickCustomGui(screen, click) }) {}
    }

    override fun draw(screen: AbstractContainerScreen<*>, graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val type = TerminalType.fromTitle(screen.title.string) ?: return
        val solver = terminalFor(screen) ?: return
        ContainerOverlays.drawFrame(graphics, screen, screen.title.string, "click the highlighted slots", mouseX, mouseY)
        val slots = screen.chestSlots()
        val hints = solver.hints(slots, screen.menu.stateId).associateBy { it.index }
        val layout = customGuiLayout(screen, type)
        val padding = TerminalGridLayout.PADDING
        graphics.fill(layout.x - padding, layout.y - padding, layout.x + layout.width + padding, layout.y + layout.height + padding, UiTheme.panel)
        graphics.outline(layout.x - padding, layout.y - padding, layout.width + 2 * padding, layout.height + 2 * padding, UiTheme.outline)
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
        val top = ContainerOverlays.TOP_BAR
        val cell = (CELL_UNIT * customGuiSize.value).roundToInt()
        return TerminalGridLayout.centered(TerminalGrid.of(type), 0, top, screen.width, screen.height - top, cell, CELL_GAP)
    }

    private fun clickCustomGui(screen: AbstractContainerScreen<*>, click: OverlayClick) {
        if (ContainerOverlays.hitsVanillaButton(screen, click.x, click.y)) {
            target.dismiss(screen)
            return
        }
        val type = TerminalType.fromTitle(screen.title.string) ?: return
        val solver = terminalFor(screen) ?: return
        val index = customGuiLayout(screen, type).slotAt(click.x, click.y)?.takeIf { it < screen.chestSlots().size } ?: return
        val player = Minecraft.getInstance().player ?: return
        if (screen.menu !== player.containerMenu || !clickAllowed(solver, index, click.shift)) return
        recordClick(solver, index, screen.menu.stateId)
        ContainerOverlays.clickSlot(screen, index, click.button)
    }

    private fun hoveredIndex(screen: AbstractContainerScreen<*>): Int? {
        val hovered = (screen as AbstractContainerScreenAccess).`gsm$getHoveredSlot`() ?: return null
        return screen.chestSlots().indexOfFirst { it === hovered }.takeIf { it >= 0 }
    }

    private fun recordVanillaClick(screen: AbstractContainerScreen<*>) {
        val solver = terminalFor(screen) ?: return
        val index = hoveredIndex(screen) ?: return
        recordClick(solver, index, screen.menu.stateId)
    }

    private fun recordClick(solver: TerminalHints, index: Int, stateId: Int) {
        if (solver.click(index, stateId) && clickSound.value) {
            ClientFeedback.playSound(SoundEvents.BLAZE_HURT, volume = 1f, pitch = 1f)
        }
    }

    private fun allowsVanillaClick(screen: AbstractContainerScreen<*>, shift: Boolean): Boolean {
        val solver = terminalFor(screen) ?: return true
        val index = hoveredIndex(screen) ?: return true
        return clickAllowed(solver, index, shift)
    }

    private fun clickAllowed(solver: TerminalHints, index: Int, shift: Boolean): Boolean {
        if (solver.blocksFinalClick(index, nowMs() - openedAt, finalClickDelay.value.toLong())) return false
        return shift || !blockWrongClicks.value || solver.allowsClick(index)
    }

    override fun onDisable() {
        currentScreen = null
        terminal = null
        target.clear()
    }

    private fun terminalFor(screen: AbstractContainerScreen<*>?): TerminalHints? {
        if (screen !== currentScreen) {
            currentScreen = screen
            openedAt = nowMs()
            terminal = screen?.title?.string
                ?.takeIf { title -> TerminalType.fromTitle(title)?.label in solvedTerminals.value }
                ?.let { TerminalHints.forTitle(it, TerminalHintStyle(ColorUtil.rgb(solutionColor.value), orderNumbers.value)) }
        }
        return terminal
    }
}

internal data class TerminalHintStyle(val solutionColor: Int = DEFAULT_COLOR, val orderNumbers: Boolean = true) {
    companion object {
        const val DEFAULT_COLOR = 0x72DDB3
    }
}

internal class TerminalHints private constructor(private val solve: (List<TerminalSlot>, Set<Int>) -> List<Hint>) {
    data class Hint(
        val index: Int,
        val color: Int = TerminalHintStyle.DEFAULT_COLOR,
        val label: String? = null,
        val fillAlpha: Int = 0x34,
        val correctClick: Boolean = true,
    )

    private val board = DungeonBoardRevision()
    private val clicks = TerminalClicks()
    private var hints = emptyList<Hint>()

    fun click(index: Int, stateId: Int): Boolean {
        val hint = hints.firstOrNull { it.index == index } ?: return false
        clicks.click(index, stateId)
        return hint.correctClick
    }

    fun allowsClick(index: Int): Boolean = hints.firstOrNull { it.index == index }?.correctClick == true

    fun blocksFinalClick(index: Int, openMs: Long, delayMs: Long): Boolean =
        openMs < delayMs && hints.singleOrNull { it.correctClick }?.index == index

    fun hints(slots: List<Slot>, stateId: Int): List<Hint> {
        val clicksAnswered = clicks.confirm(stateId)
        if (board.update(slots) || clicksAnswered) {
            hints = solve(slots.mapNotNull(::terminalSlot), clicks.clicked)
        }
        return hints
    }

    companion object {
        private val colorTitle = Regex("""Select all the ([A-Za-z ]+) items!""")
        private val letterTitle = Regex("""What starts with: '([A-Za-z])'\?""")
        private val orderColors = listOf(0x83FF9E, 0x6F829B, 0x7C6D87)

        fun forTitle(title: String, style: TerminalHintStyle = TerminalHintStyle()): TerminalHints? {
            val color = colorTitle.matchEntire(title)?.groupValues?.get(1)
            val letter = letterTitle.matchEntire(title)?.groupValues?.get(1)?.single()
            val solution = style.solutionColor
            return when {
                color != null -> TerminalHints { slots, _ -> TerminalSolvers.selectColor(slots, color).map { Hint(it, solution) } }
                letter != null -> TerminalHints { slots, clicked ->
                    TerminalSolvers.startsWith(slots, letter, clicked).map { Hint(it, solution) }
                }
                title == "Correct all the panes!" -> TerminalHints { slots, _ ->
                    TerminalSolvers.correctPanes(slots).map { Hint(it, solution) }
                }
                title == "Click the button on time!" -> TerminalHints { slots, _ ->
                    TerminalSolvers.melody(slots).mapIndexed { i, index -> Hint(index, 0x83FF9E, correctClick = i > 0) }
                }
                title == "Click in order!" -> TerminalHints { slots, _ ->
                    TerminalSolvers.clickInOrder(slots).take(3).mapIndexed { i, hint ->
                        val label = hint.order.toString().takeIf { style.orderNumbers }
                        Hint(hint.index, orderColors[i], label, if (i == 0) 0xA0 else 0x28, correctClick = i == 0)
                    }
                }
                title == "Change all to same color!" -> TerminalHints { slots, _ ->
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

internal fun terminalSlot(slot: Slot): TerminalSlot? {
    val item = slot.item
    if (item.isEmpty) return null
    return TerminalSlot(slot.index, itemPath(item), item.hoverName.string, item.count, markedByGlint(item))
}

internal fun itemPath(item: ItemStack): String = BuiltInRegistries.ITEM.getKey(item.item).path

private fun markedByGlint(item: ItemStack): Boolean =
    item.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE) == true && !glintsByDefault(item.item)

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
