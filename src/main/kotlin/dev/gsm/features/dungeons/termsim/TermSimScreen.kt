package dev.gsm.features.dungeons.termsim

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.features.dungeons.TerminalBoardView
import dev.gsm.features.dungeons.TerminalCellViews
import dev.gsm.features.dungeons.TerminalGrid
import dev.gsm.features.dungeons.TerminalGridLayout
import dev.gsm.features.dungeons.TerminalSlot
import dev.gsm.features.dungeons.TerminalSolver
import dev.gsm.features.dungeons.TerminalType
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import dev.gsm.util.OverlayButton
import dev.gsm.util.nowMs
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.Button
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.util.Locale
import kotlin.math.floor
import kotlin.random.Random

internal class TermSimScreen(startMode: TermSimMode?) : Screen(Component.literal("terminal simulator")) {
    private val records = TerminalSimulator.records
    private var session: TermSimSession? = startMode?.let(::newSession)
    private var confirmReset = false
    private val stacks = HashMap<TerminalSlot, ItemStack>()
    private var solver: TermSimSolver? = null
    private var solverBoard: TermSimBoard? = null

    override fun init() {
        val current = session
        if (current == null) addPicker() else addBackButton()
    }

    private fun addPicker() {
        val buttonCount = TerminalType.entries.size + 2
        val columns = if (height < buttonCount * ROW_STEP + PICKER_HEADER) 2 else 1
        val rows = (buttonCount + columns - 1) / columns
        val buttonWidth = minOf(BUTTON_WIDTH, (width - MARGIN * (columns + 1)) / columns).coerceAtLeast(1)
        val left = (width - buttonWidth * columns - MARGIN * (columns - 1)) / 2
        val top = ((height - rows * ROW_STEP + PICKER_HEADER) / 2).coerceAtLeast(PICKER_HEADER)
        fun button(index: Int, label: String, onPress: () -> Unit) {
            val x = left + (index % columns) * (buttonWidth + MARGIN)
            val y = top + index / columns * ROW_STEP
            val text = font.plainSubstrByWidth(label, (buttonWidth - MARGIN).coerceAtLeast(0))
            addRenderableWidget(Button.builder(Component.literal(text)) { onPress() }.bounds(x, y, buttonWidth, BUTTON_HEIGHT).build())
        }
        TerminalType.entries.forEachIndexed { index, type ->
            button(index, pickerLabel(type)) { start(TermSimMode.Single(type)) }
        }
        button(buttonCount - 2, "random") { start(TermSimMode.Shuffle) }
        val resetLabel = if (confirmReset) "click again to reset pbs" else "reset pbs"
        button(buttonCount - 1, resetLabel, ::resetRecords)
    }

    private fun addBackButton() {
        addRenderableWidget(Button.builder(Component.literal("back")) { onClose() }
            .bounds(MARGIN, MARGIN, BACK_WIDTH, BUTTON_HEIGHT).build())
    }

    override fun onClose() {
        if (session == null) return super.onClose()
        session = null
        stacks.clear()
        rebuildWidgets()
    }

    private fun pickerLabel(type: TerminalType): String {
        val best = records.best(type)?.let { "pb ${seconds(it)}" } ?: "no pb"
        return "${type.label.lowercase()}, $best"
    }

    private fun start(mode: TermSimMode) {
        confirmReset = false
        session = newSession(mode)
        rebuildWidgets()
    }

    private fun resetRecords() {
        if (confirmReset) {
            records.clear()
            TerminalSimulator.saveRecords()
            ClientFeedback.sendClientMessage("terminal simulator pbs reset")
        }
        confirmReset = !confirmReset
        rebuildWidgets()
    }

    private fun newSession(mode: TermSimMode) = TermSimSession(
        mode, records, Random.Default, ::nowMs, { type, random -> TermSimBoards.create(type, random, itemPool) },
        TerminalSimulator::saveRecords,
    )

    override fun tick() {
        val current = session ?: return
        current.tick()
        solver(current.board)?.let { TerminalSolver.playMelodyBeat(it.melodyBeat(nowMs())) }
    }

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractRenderState(graphics, mouseX, mouseY, a)
        val current = session
        if (current == null) {
            graphics.centeredText(font, "terminal simulator", width / 2, MARGIN, UiTheme.text)
            return
        }
        drawSession(graphics, current, mouseX, mouseY)
    }

    private fun drawSession(graphics: GuiGraphicsExtractor, current: TermSimSession, mouseX: Int, mouseY: Int) {
        val board = current.board
        graphics.centeredText(font, board.title, width / 2, MARGIN + 4, UiTheme.text)
        val best = records.best(board.type)?.let { ", pb ${seconds(it)}" }.orEmpty()
        val status = "${seconds(current.elapsedMs)}, misclicks ${current.misclicks}$best"
        graphics.centeredText(font, status, width / 2, MARGIN + 16, UiTheme.muted)
        current.lastRun?.let { run ->
            val note = if (run.newBest) " new pb" else ""
            val text = "last ${run.type.label.lowercase()} ${seconds(run.millis)}, misclicks ${run.misclicks}$note"
            graphics.centeredText(font, text, width / 2, MARGIN + 28, if (run.newBest) UiTheme.accent else UiTheme.muted)
        }
        val layout = layout(board)
        val gui = customGui(board)
        val hovered = if (gui != null) drawCustomGui(graphics, gui, layout, mouseX, mouseY) else drawItemGrid(graphics, board, layout, mouseX, mouseY)
        hovered?.let { graphics.setTooltipForNextFrame(font, it, mouseX, mouseY) }
    }

    private fun drawCustomGui(
        graphics: GuiGraphicsExtractor, gui: TermSimSolver, layout: TerminalGridLayout, mouseX: Int, mouseY: Int,
    ): ItemStack? {
        TerminalSolver.drawCustomGui(graphics, gui.solver, TerminalBoardView(layout, gui.slots, gui.hints(nowMs())), mouseX, mouseY)
        return layout.slotAt(mouseX, mouseY)?.let(gui.board::slot)?.let(::stack)
    }

    private fun drawItemGrid(
        graphics: GuiGraphicsExtractor, board: TermSimBoard, layout: TerminalGridLayout, mouseX: Int, mouseY: Int,
    ): ItemStack? {
        val padding = TerminalGridLayout.PADDING
        RoundedBoxes.outlined(
            graphics, layout.x - padding, layout.y - padding, layout.x + layout.width + padding, layout.y + layout.height + padding,
            UiTheme.panel, UiTheme.outline,
        )
        var hovered: ItemStack? = null
        for (cell in layout.cells) {
            val slot = board.slot(cell.slot)
            val view = TerminalCellViews.view(board.type, slot, null)
            graphics.fill(cell.x, cell.y, cell.x + cell.size, cell.y + cell.size, view.fill)
            val inside = cell.contains(mouseX, mouseY)
            if (inside) graphics.fill(cell.x, cell.y, cell.x + cell.size, cell.y + cell.size, HOVER_TINT)
            if (slot == null) continue
            val stack = stack(slot)
            val itemX = cell.x + (cell.size - ITEM_SIZE) / 2
            val itemY = cell.y + (cell.size - ITEM_SIZE) / 2
            graphics.item(stack, itemX, itemY)
            graphics.itemDecorations(font, stack, itemX, itemY, view.label)
            if (inside) hovered = stack
        }
        return hovered
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (super.mouseClicked(event, doubleClick)) return true
        val current = session ?: return false
        val button = when (event.button()) {
            InputConstants.MOUSE_BUTTON_RIGHT -> OverlayButton.RIGHT
            InputConstants.MOUSE_BUTTON_LEFT, InputConstants.MOUSE_BUTTON_MIDDLE -> OverlayButton.LEFT
            else -> return false
        }
        val board = current.board
        val index = layout(board).slotAt(floor(event.x()).toInt(), floor(event.y()).toInt()) ?: return false
        val solver = solver(board)
        solver?.beforeClick(index, button, nowMs())
        when (current.click(index, button)) {
            TermSimClick.CORRECT -> if (solver == null || !TerminalSolver.playRisingPitch(solver.solver)) {
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, volume = 1f, pitch = 1f)
            }
            TermSimClick.SOLVED -> {
                stacks.clear()
                ClientFeedback.playSound(SoundEvents.PLAYER_LEVELUP, volume = 1f, pitch = 1f)
            }
            TermSimClick.WRONG -> ClientFeedback.playSound(SoundEvents.VILLAGER_NO, volume = 0.6f, pitch = 1f)
            TermSimClick.IGNORED -> Unit
        }
        return true
    }

    private fun layout(board: TermSimBoard): TerminalGridLayout =
        if (customGui(board) != null) TerminalSolver.customGuiLayout(board.type, width, height)
        else TerminalGridLayout.centered(TerminalGrid.of(board.type), 0, HEADER, width, height - HEADER, CELL_SIZE, CELL_GAP)

    private fun customGui(board: TermSimBoard): TermSimSolver? = solver(board)?.takeIf { TerminalSolver.showsCustomGui }

    private fun solver(board: TermSimBoard): TermSimSolver? {
        if (solverBoard !== board) {
            solverBoard = board
            solver = TerminalSolver.practiceSolver(board.title)?.let { TermSimSolver(board, it) }
        }
        return solver
    }

    private fun stack(slot: TerminalSlot): ItemStack = stacks.getOrPut(slot) {
        val item = Identifier.tryParse(slot.item)?.let { BuiltInRegistries.ITEM.getOptional(it).orElse(null) } ?: Items.BARRIER
        ItemStack(item, slot.count).apply { if (slot.enchanted) set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true) }
    }

    override fun isPauseScreen() = false

    private companion object {
        const val MARGIN = 8
        const val HEADER = 44
        const val PICKER_HEADER = 28
        const val CELL_SIZE = 26
        const val CELL_GAP = 2
        const val ITEM_SIZE = 16
        const val HOVER_TINT = 0x40FFFFFF
        const val BUTTON_WIDTH = 200
        const val BUTTON_HEIGHT = 20
        const val BACK_WIDTH = 50
        const val ROW_STEP = 24

        val itemPool: List<TermSimItem> by lazy {
            BuiltInRegistries.ITEM.mapNotNull { item ->
                val path = BuiltInRegistries.ITEM.getKey(item).path
                val glints = item.components().has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)
                if (item == Items.AIR || glints || "pane" in path) return@mapNotNull null
                TermSimItem(path, ItemStack(item).hoverName.string)
            }
        }

        fun seconds(millis: Long): String = String.format(Locale.US, "%.2fs", millis / 1000.0)
    }
}
