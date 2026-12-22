package dev.gsm.features.dungeons.termsim

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.features.dungeons.TerminalBoardView
import dev.gsm.features.dungeons.TerminalCellViews
import dev.gsm.features.dungeons.TerminalGrid
import dev.gsm.features.dungeons.TerminalGridLayout
import dev.gsm.features.dungeons.TerminalSlot
import dev.gsm.features.dungeons.TerminalSolver
import dev.gsm.features.dungeons.TerminalType
import dev.gsm.ui.screen.ThemedButton
import dev.gsm.ui.screen.drawCaption
import dev.gsm.ui.skija.RoundedBoxes
import dev.gsm.ui.skija.UiTheme
import dev.gsm.util.ClientFeedback
import dev.gsm.util.OverlayButton
import dev.gsm.util.nowMs
import net.minecraft.client.gui.GuiGraphicsExtractor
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

internal class TermSimScreen(startMode: TermSimMode?) : Screen(Component.literal("Terminal Simulator")) {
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
        val picker = pickerLayout()
        fun button(index: Int, label: String, detail: String? = null, onPress: () -> Unit) {
            val x = picker.left + PANEL_PADDING + (index % picker.columns) * (picker.buttonWidth + BUTTON_GAP)
            val y = picker.top + PICKER_HEADER + index / picker.columns * (BUTTON_HEIGHT + BUTTON_GAP)
            addRenderableWidget(ThemedButton(font, x, y, picker.buttonWidth, BUTTON_HEIGHT, label, detail) { onPress() })
        }
        TerminalType.entries.forEachIndexed { index, type ->
            button(index, type.label, records.best(type)?.let { "PB ${seconds(it)}" } ?: "No PB") { start(TermSimMode.Single(type)) }
        }
        button(BUTTON_COUNT - 2, "Random") { start(TermSimMode.Shuffle) }
        button(BUTTON_COUNT - 1, if (confirmReset) "Click Again to Reset PBs" else "Reset PBs", onPress = ::resetRecords)
    }

    private data class PickerLayout(val left: Int, val top: Int, val width: Int, val height: Int, val columns: Int, val buttonWidth: Int)

    private fun pickerLayout(): PickerLayout {
        fun panelHeight(columns: Int) =
            PICKER_HEADER + (BUTTON_COUNT + columns - 1) / columns * (BUTTON_HEIGHT + BUTTON_GAP) - BUTTON_GAP + PANEL_PADDING
        val columns = if (height < panelHeight(1) + MARGIN * 2) 2 else 1
        val space = width - MARGIN * 2 - PANEL_PADDING * 2 - BUTTON_GAP * (columns - 1)
        val buttonWidth = minOf(BUTTON_WIDTH, space / columns).coerceAtLeast(1)
        val panelWidth = buttonWidth * columns + BUTTON_GAP * (columns - 1) + PANEL_PADDING * 2
        val panelHeight = panelHeight(columns)
        return PickerLayout((width - panelWidth) / 2, ((height - panelHeight) / 2).coerceAtLeast(0), panelWidth, panelHeight, columns, buttonWidth)
    }

    private fun addBackButton() {
        addRenderableWidget(ThemedButton(font, MARGIN, MARGIN, BACK_WIDTH, BUTTON_HEIGHT, "Back") { onClose() })
    }

    override fun extractBackground(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, a: Float) {
        super.extractBackground(graphics, mouseX, mouseY, a)
        if (session != null) return
        val picker = pickerLayout()
        RoundedBoxes.outlined(
            graphics, picker.left, picker.top, picker.left + picker.width, picker.top + picker.height, UiTheme.panel, UiTheme.outline,
        )
        graphics.text(font, title, picker.left + PANEL_PADDING, picker.top + PANEL_PADDING, UiTheme.text, false)
    }

    override fun onClose() {
        if (session == null) return super.onClose()
        session = null
        stacks.clear()
        rebuildWidgets()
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
        session?.let { drawSession(graphics, it, mouseX, mouseY) }
    }

    private fun drawSession(graphics: GuiGraphicsExtractor, current: TermSimSession, mouseX: Int, mouseY: Int) {
        val board = current.board
        drawHeader(graphics, current)
        val layout = layout(board)
        val gui = customGui(board)
        val hovered = if (gui != null) drawCustomGui(graphics, gui, layout, mouseX, mouseY) else drawItemGrid(graphics, board, layout, mouseX, mouseY)
        hovered?.let { graphics.setTooltipForNextFrame(font, it, mouseX, mouseY) }
    }

    private fun drawHeader(graphics: GuiGraphicsExtractor, current: TermSimSession) {
        val board = current.board
        val best = records.best(board.type)?.let { ", PB ${seconds(it)}" }.orEmpty()
        val lines = listOfNotNull(
            board.title to UiTheme.text,
            "${seconds(current.elapsedMs)}, ${misclicks(current.misclicks)}$best" to UiTheme.secondary,
            current.lastRun?.let { run ->
                val note = if (run.newBest) ", new PB" else ""
                "Last: ${run.type.label} ${seconds(run.millis)}, ${misclicks(run.misclicks)}$note" to if (run.newBest) UiTheme.accent else UiTheme.muted
            },
        )
        drawCaption(graphics, font, width / 2, HEADER_TOP, *lines.toTypedArray())
    }

    private fun misclicks(count: Int) = if (count == 1) "1 misclick" else "$count misclicks"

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
        const val HEADER = 48
        const val HEADER_TOP = 4
        const val PANEL_PADDING = 8
        const val PICKER_HEADER = 24
        const val CELL_SIZE = 26
        const val CELL_GAP = 2
        const val ITEM_SIZE = 16
        const val HOVER_TINT = 0x40FFFFFF
        const val BUTTON_WIDTH = 200
        const val BUTTON_HEIGHT = 20
        const val BACK_WIDTH = 50
        const val BUTTON_GAP = 4
        val BUTTON_COUNT = TerminalType.entries.size + 2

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
