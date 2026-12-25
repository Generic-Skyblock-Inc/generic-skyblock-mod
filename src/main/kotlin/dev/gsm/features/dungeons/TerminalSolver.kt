package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerClickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.EntityAttackEvent
import dev.gsm.core.event.EntityInteractEvent
import dev.gsm.core.event.ServerTickEvent
import dev.gsm.core.event.SoundPacketEvent
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.ContainerOverlay
import dev.gsm.util.ContainerOverlays
import dev.gsm.util.OverlayButton
import dev.gsm.util.OverlayClick
import dev.gsm.util.OverlayTarget
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.highlightSlotAt
import dev.gsm.util.nowMs
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.Entity
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import kotlin.math.abs

@GsmFeature
internal object TerminalSolver : Feature(
    "terminal_solvers", "Terminal Solvers", "shows which slots to click", Category.DUNGEONS,
    setOf(SkyBlockIsland.CATACOMBS), defaultEnabled = true,
), ContainerOverlay {
    private const val SLOT_SIZE = 16
    private const val BRIGHT_FILL_ALPHA = 0x80
    private const val DIM_FILL_ALPHA = 0x1C
    private const val DIM_BORDER_ALPHA = 0x48
    private const val VANILLA_PATH_WIDTH = 1.5f
    private const val VANILLA_SLOT_PITCH = 18f
    private const val PATH_STOPS = 3
    private const val LAST_CLICK_VOLUME = 0.85f
    private const val RISING_VOLUME = 0.75f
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
    private val blockWrong = toggle("block_wrong", "Block Wrong Clicks").describedAs("hold sneak to bypass")
    private val clickLimit = toggle("click_limit", "Click Limit", true)
        .describedAs("skips clicks hypixel would drop, it takes 5 per 10 ticks")
    private val openGuard = toggle("open_guard", "Terminal Open Guard")
        .describedAs("blocks repeat clicks on a terminal until it opens")
    private val customGui = group("Custom GUI") { toggle("custom_gui", "Custom Terminal GUI") }
    private val guiLook = group("Custom GUI") {
        dropdown("gui_look", "GUI Look", TerminalLook.labels, TerminalLook.TILES.label, visibleWhen = { customGui.value })
    }
    private val customGuiSize = group("Custom GUI") {
        slider("custom_gui_size", "GUI Size", 1.5, 1.0..3.0, visibleWhen = { customGui.value })
    }
    private val pathLines = group("Speed Aids") {
        toggle("path_lines", "Path Lines").describedAs("lines to the next clicks along the shortest mouse path")
    }
    private val dimLaterTargets = group("Speed Aids") { toggle("dim_later_targets", "Dim Later Targets") }
    private val hoverOutline = group("Speed Aids") { toggle("hover_outline", "Hover Outline") }
    private val risingPitch = group("Speed Aids") {
        toggle("rising_pitch", "Rising Click Pitch").describedAs("click pitch rises as the terminal fills")
    }
    private val melodyMetronome = group("Speed Aids") {
        toggle("melody_metronome", "Melody Metronome").describedAs("ticks before the melody pane lines up")
    }
    private val hypixelClickSound by lazy { SoundEvents.NOTE_BLOCK_PLING.value().location() }
    private val target = OverlayTarget()
    private val clickBudget = TerminalClickBudget()
    private val openGuardState = TerminalOpenGuard()
    private var metronome = MelodyMetronome()
    private var currentScreen: AbstractContainerScreen<*>? = null
    private var terminal: TerminalHints? = null

    init {
        ContainerOverlays.register(this)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (event.actionbar) return@listen
            if (TerminalOpenGuard.isRefusal(event.plain)) openGuardState.release()
            if (TerminalClickBudget.isCompletionLine(event.plain)) clickBudget.completionLine()
            val player = Minecraft.getInstance().player ?: return@listen
            if (completeSound.value && TerminalChat.terminalSolver(event.plain) == player.gameProfile.name()) {
                ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, volume = 1f, pitch = 1f)
            }
        }
        listen<ServerTickEvent>(GsmMod.events) { clickBudget.serverTick() }
        listen<SoundPacketEvent>(GsmMod.events) { sound ->
            if (sound.id == hypixelClickSound && TerminalClickBudget.isClickPling(sound.volume, sound.pitch)) clickBudget.pling()
        }
        listen<SoundPlayCheck>(GsmMod.events) { check ->
            if (clickSound.value && terminal != null && check.sound.identifier == hypixelClickSound) check.cancel()
        }
        listen<ClientTickEvent>(GsmMod.events) {
            val screen = it.client.gui.screen() as? AbstractContainerScreen<*>
            val solver = terminalFor(screen)
            if (screen != null && solver != null) refresh(solver, screen)
        }
        listen<ContainerClickEvent>(GsmMod.events, handler = ::onContainerClick)
        listen<ContainerRenderEvent>(GsmMod.events, handler = ::highlightVanillaSlots)
        listen<EntityInteractEvent>(GsmMod.events) { if (blocksTerminalOpen(it.entity)) it.cancel() }
        listen<EntityAttackEvent>(GsmMod.events) { if (blocksTerminalOpen(it.entity)) it.cancel() }
        GsmMod.events.subscribe<WorldChangeEvent> { onDisable() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && enabled && terminalTypeFor(screen) != null) {
                openGuardState.release()
                if (customGui.value) bindCustomGui(screen)
            }
        }
    }

    override fun covers(screen: AbstractContainerScreen<*>): Boolean =
        enabled && customGui.value && GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS && target.shows(screen) &&
            terminalFor(screen) != null

    override fun hoveredStack(screen: AbstractContainerScreen<*>, mouseX: Int, mouseY: Int): ItemStack? {
        val type = terminalTypeFor(screen) ?: return null
        val index = customGuiLayout(type, screen.width, screen.height).slotAt(mouseX, mouseY) ?: return null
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
        val hints = refresh(solver, screen)
        val layout = customGuiLayout(type, screen.width, screen.height)
        val board = TerminalBoardView(layout, screen.chestSlots().map(::terminalSlot), hints)
        drawCustomGui(graphics, solver, board, mouseX, mouseY)
    }

    val showsCustomGui: Boolean get() = enabled && customGui.value

    fun practiceSolver(title: String): TerminalHints? = if (enabled) solverFor(title) else null

    fun customGuiLayout(type: TerminalType, screenWidth: Int, screenHeight: Int): TerminalGridLayout =
        TerminalLooks.layout(look(), type, screenWidth, screenHeight, customGuiSize.value)

    fun drawCustomGui(graphics: GuiGraphicsExtractor, solver: TerminalHints, board: TerminalBoardView, mouseX: Int, mouseY: Int) {
        val accent = ColorUtil.withAlpha(solutionColor.value, 0xFF)
        val frame = TerminalLookFrame(
            solver.type, board.layout, board.hints, board.slots, solver.melody, aids(solver), accent, mouseX, mouseY,
        )
        TerminalLooks.draw(graphics, Minecraft.getInstance().font, look(), frame)
    }

    private fun highlightVanillaSlots(event: ContainerRenderEvent) {
        val screen = event.screen
        val solver = terminalFor(screen) ?: return
        if (covers(screen)) return
        val slots = screen.chestSlots()
        val aids = aids(solver)
        for (hint in refresh(solver, screen)) {
            val slot = slots.getOrNull(hint.index)?.takeIf { it.isActive } ?: continue
            val x = slotScreenX(screen, slot)
            val y = slotScreenY(screen, slot)
            when {
                aids.brightSlot == null -> event.highlightSlot(slot, hint.color, hint.label, fillAlpha = hint.fillAlpha)
                aids.dims(hint.index) -> highlightSlotAt(event.graphics, x, y, hint.color, DIM_FILL_ALPHA, DIM_BORDER_ALPHA, hint.label)
                else -> event.highlightSlot(slot, hint.color, hint.label, fillAlpha = BRIGHT_FILL_ALPHA)
            }
            if (aids.hoverOutline && event.mouseX in x until x + SLOT_SIZE && event.mouseY in y until y + SLOT_SIZE) {
                TerminalSpeedAids.drawHoverOutline(event.graphics, x, y, SLOT_SIZE)
            }
        }
        val points = aids.path.mapNotNull { index ->
            slots.getOrNull(index)?.let { AidPoint(slotScreenX(screen, it) + SLOT_SIZE / 2f, slotScreenY(screen, it) + SLOT_SIZE / 2f) }
        }
        TerminalSpeedAids.drawPath(event.graphics, points, VANILLA_PATH_WIDTH, VANILLA_SLOT_PITCH)
    }

    private fun onContainerClick(event: ContainerClickEvent) {
        val screen = Minecraft.getInstance().gui.screen() as? AbstractContainerScreen<*> ?: return
        if (screen.menu.containerId != event.containerId || terminalTypeFor(screen) == null) return
        val solver = terminalFor(screen)
        val slots = screen.chestSlots()
        val slotIndex = slots.indexOfFirst { it.index == event.slot }.takeIf { it >= 0 }
        val now = nowMs()
        val delta = if (event.button == 1) -1 else 1
        if (solver != null && slotIndex != null) {
            solver.hints(slots, screen.menu.stateId, now)
            if (blockWrong.value && !Minecraft.getInstance().hasShiftDown() && !solver.allows(slotIndex, delta)) {
                event.cancel()
                return
            }
        }
        if (clickLimit.value && clickBudget.spent) {
            event.cancel()
            return
        }
        clickBudget.clickSent()
        if (solver != null && slotIndex != null) recordClick(solver, slotIndex, screen.menu.stateId, now, delta)
    }

    private fun blocksTerminalOpen(entity: Entity): Boolean {
        val client = Minecraft.getInstance()
        if (!openGuard.value || client.gui.screen() != null) return false
        val level = client.level ?: return false
        val pending = TerminalOpenGuard.pendingTerminal(level, entity) ?: return false
        return openGuardState.blocksClick(pending, nowMs())
    }

    private fun refresh(solver: TerminalHints, screen: AbstractContainerScreen<*>): List<TerminalHints.Hint> {
        val hints = solver.hints(screen.chestSlots(), screen.menu.stateId, nowMs())
        playMelodyBeat(metronome.beat(solver.melody))
        return hints
    }

    private fun aids(solver: TerminalHints) = TerminalAids(
        path = if (pathLines.value) solver.route.take(PATH_STOPS) else emptyList(),
        brightSlot = if (dimLaterTargets.value) solver.nextTarget else null,
        hoverOutline = hoverOutline.value,
    )

    private fun look(): TerminalLook = TerminalLook.of(guiLook.value)

    private fun clickCustomGui(screen: AbstractContainerScreen<*>, click: OverlayClick) {
        val type = terminalTypeFor(screen) ?: return
        val solver = terminalFor(screen) ?: return
        val index = customGuiLayout(type, screen.width, screen.height).slotAt(click.x, click.y) ?: return
        val slot = screen.chestSlots().getOrNull(index)?.takeIf { it.isActive && (it.hasItem() || solver.hasItem(it.index)) } ?: return
        clickTerminal(screen, type, slot, click.button)
    }

    fun clickTerminal(screen: AbstractContainerScreen<*>, type: TerminalType, slot: Slot, button: OverlayButton) {
        val menu = screen.menu
        if (menu !== Minecraft.getInstance().player?.containerMenu) return
        if (type == TerminalType.RUBIX && button == OverlayButton.RIGHT) {
            val item = slot.item.copy()
            val carried = menu.carried.copy()
            ContainerOverlays.clickSlot(screen, slot.index, OverlayButton.RIGHT)
            slot.set(item)
            menu.carried = carried
        } else {
            ContainerOverlays.middleClickSlot(screen, slot.index)
        }
    }

    private fun recordClick(solver: TerminalHints, index: Int, stateId: Int, now: Long, delta: Int) {
        if (!solver.click(index, stateId, now, delta)) return
        if (!playRisingPitch(solver) && clickSound.value) ClientFeedback.playSound(SoundEvents.BLAZE_HURT, volume = 1f, pitch = 1f)
    }

    fun playRisingPitch(solver: TerminalHints): Boolean {
        if (!risingPitch.value || solver.type == TerminalType.MELODY) return false
        val remaining = solver.remainingClicks
        when {
            remaining == 1 -> ClientFeedback.playSound(
                SoundEvents.NOTE_BLOCK_CHIME.value(), LAST_CLICK_VOLUME, TerminalSpeedAids.LAST_CLICK_PITCH,
            )
            remaining > 1 -> ClientFeedback.playSound(
                SoundEvents.EXPERIENCE_ORB_PICKUP, RISING_VOLUME, TerminalSpeedAids.risingPitch(remaining, solver.totalClicks),
            )
        }
        return true
    }

    fun playMelodyBeat(beat: MelodyBeat?) {
        if (!melodyMetronome.value) return
        when (beat) {
            MelodyBeat.TWO_AWAY -> ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_HAT.value(), 0.6f, 0.9f)
            MelodyBeat.ONE_AWAY -> ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_HAT.value(), 0.85f, 1.35f)
            MelodyBeat.ALIGNED -> ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_CHIME.value(), 0.9f, 1.8f)
            null -> Unit
        }
    }

    override fun onDisable() {
        currentScreen = null
        terminal = null
        target.clear()
        clickBudget.clear()
        openGuardState.release()
    }

    fun terminalTypeFor(screen: AbstractContainerScreen<*>): TerminalType? {
        val menu = screen.menu as? ChestMenu ?: return null
        val type = TerminalType.fromTitle(screen.title.string) ?: return null
        return type.takeIf { it.matchesWindow(menu.rowCount, menu.slots.size, screen.chestSlots().size) }
    }

    private fun terminalFor(screen: AbstractContainerScreen<*>?): TerminalHints? {
        val validScreen = screen?.takeIf { GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS && terminalTypeFor(it) != null }
        if (validScreen !== currentScreen) {
            currentScreen = validScreen
            metronome = MelodyMetronome()
            terminal = validScreen?.title?.string?.let(::solverFor)
        }
        return terminal
    }

    private fun solverFor(title: String): TerminalHints? {
        if (TerminalType.fromTitle(title)?.label !in solvedTerminals.value) return null
        return TerminalHints.forTitle(title, TerminalHintStyle(ColorUtil.rgb(solutionColor.value), orderNumbers.value, pingQueue.value))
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

internal class TerminalSolution(
    val hints: List<TerminalHints.Hint> = emptyList(),
    val remaining: List<Int> = emptyList(),
    val melody: MelodyState? = null,
)

internal class TerminalHints private constructor(
    val type: TerminalType,
    private val pingQueue: Boolean,
    private val allowMultipleClicks: Boolean = false,
    private val solve: (slots: List<TerminalSlot>, clicks: TerminalClicks, predict: Boolean) -> TerminalSolution,
) {
    data class Hint(
        val index: Int,
        val color: Int = TerminalHintStyle.DEFAULT_COLOR,
        val label: String? = null,
        val fillAlpha: Int = 0x34,
        val correctClick: Boolean = true,
        val delta: Int = 0,
        val rank: Int = 0,
    )

    val expectedSlots: Int = type.chestSize
    private val clicks = TerminalClicks()
    private val router = TerminalRoute()
    private var board = emptyList<TerminalSlot>()
    private var shown = TerminalSolution()
    private var predicted = TerminalSolution()
    private var lastClicked: Int? = null
    private var heldStateId: Int? = null
    private var heldAtMs = 0L

    var totalClicks = 0
        private set

    val melody: MelodyState? get() = shown.melody

    val remainingClicks: Int get() = predicted.remaining.size

    val route: List<Int>
        get() = when (type) {
            TerminalType.NUMBERS -> predicted.remaining
            TerminalType.MELODY -> emptyList()
            else -> router.update(predicted.remaining, lastClicked)
        }

    val nextTarget: Int? get() = if (type == TerminalType.NUMBERS) null else route.firstOrNull()

    fun allows(index: Int, delta: Int): Boolean {
        if (index == predicted.melody?.button) return true
        val hint = predicted.hints.firstOrNull { it.index == index && it.correctClick } ?: return false
        return hint.delta == 0 || hint.delta > 0 == delta > 0
    }

    fun click(index: Int, stateId: Int, nowMs: Long = 0L, delta: Int = 1): Boolean {
        val hint = shown.hints.firstOrNull { it.index == index } ?: return false
        if (!hint.correctClick) return false
        clicks.click(index, stateId, nowMs, delta, allowMultiple = allowMultipleClicks)
        if (allowMultipleClicks) {
            heldStateId = stateId
            heldAtMs = nowMs
        }
        lastClicked = index
        solveBoard()
        totalClicks = maxOf(totalClicks, remainingClicks + 1)
        return true
    }

    fun hints(slots: List<Slot>, stateId: Int, nowMs: Long = 0L): List<Hint> {
        if (slots.size != expectedSlots) {
            board = emptyList()
            shown = TerminalSolution()
            predicted = shown
            return shown.hints
        }
        return hintsForBoard(slots.mapNotNull(::terminalSlot), stateId, nowMs)
    }

    fun hintsForBoard(slots: List<TerminalSlot>, stateId: Int, nowMs: Long = 0L): List<Hint> {
        clicks.confirm(stateId)
        clicks.expire(nowMs)
        if (!holdsBoard(stateId, nowMs)) board = slots
        solveBoard()
        return shown.hints
    }

    fun hasItem(index: Int): Boolean = board.any { it.index == index }

    private fun holdsBoard(stateId: Int, nowMs: Long): Boolean {
        if (heldStateId == stateId && nowMs - heldAtMs < TerminalClicks.PENDING_TIMEOUT_MS) return true
        heldStateId = null
        return false
    }

    private fun solveBoard() {
        shown = solve(board, clicks, pingQueue)
        predicted = if (pingQueue) shown else solve(board, clicks, true)
    }

    companion object {
        private val colorTitle = Regex("""Select all the ([A-Za-z ]+) items!""")
        private val letterTitle = Regex("""What starts with: '([A-Za-z])'\?""")
        private val orderColors = listOf(0x55FF55, 0xFFAA00, 0xFF5555)

        fun forTitle(title: String, style: TerminalHintStyle = TerminalHintStyle()): TerminalHints? {
            val plain = stripFormatting(title).trim()
            val color = colorTitle.matchEntire(plain)?.groupValues?.get(1)
            val letter = letterTitle.matchEntire(plain)?.groupValues?.get(1)?.single()
            val solution = style.solutionColor
            val queue = style.pingQueue
            return when {
                color != null -> TerminalHints(TerminalType.SELECT, queue) { slots, clicks, predict ->
                    val skip = if (predict) clicks.pendingSlots else emptySet()
                    targets(TerminalSolvers.selectColor(slots, color, skip), solution)
                }
                letter != null -> TerminalHints(TerminalType.STARTS_WITH, queue) { slots, clicks, predict ->
                    val clicked = if (predict) clicks.effectiveClicked else clicks.clicked
                    targets(TerminalSolvers.startsWith(slots, letter, clicked), solution)
                }
                plain == "Correct all the panes!" -> TerminalHints(TerminalType.PANES, queue) { slots, clicks, predict ->
                    val skip = if (predict) clicks.pendingSlots else emptySet()
                    targets(TerminalSolvers.correctPanes(slots, skip), solution)
                }
                plain == "Click the button on time!" -> TerminalHints(TerminalType.MELODY, queue) { slots, _, _ ->
                    val hints = TerminalSolvers.melody(slots).mapIndexed { i, index -> Hint(index, 0x83FF9E, correctClick = i > 0) }
                    TerminalSolution(hints, melody = TerminalSolvers.melodyState(slots))
                }
                plain == "Click in order!" -> TerminalHints(TerminalType.NUMBERS, queue) { slots, clicks, predict ->
                    val skip = if (predict) clicks.pendingSlots else emptySet()
                    val order = TerminalSolvers.clickInOrder(slots, skip)
                    val hints = order.take(3).mapIndexed { i, hint ->
                        val label = hint.order.toString().takeIf { style.orderNumbers }
                        Hint(hint.index, orderColors[i], label, if (i == 0) 0xA0 else 0x28, correctClick = i == 0, rank = i)
                    }
                    TerminalSolution(hints, order.map(OrderedTerminalSlot::index))
                }
                plain == "Change all to same color!" -> TerminalHints(TerminalType.RUBIX, queue, allowMultipleClicks = true) { slots, clicks, predict ->
                    val pending = if (predict) clicks.pendingDeltas() else emptyMap()
                    val deltas = TerminalSolvers.rubix(slots, pending)?.deltas.orEmpty()
                    val hints = deltas.map { (index, delta) ->
                        val label = "${abs(delta)}${if (delta > 0) "L" else "R"}"
                        Hint(index, if (delta > 0) solution else 0xE7B878, label, delta = delta)
                    }
                    TerminalSolution(hints, deltas.flatMap { (index, delta) -> List(abs(delta)) { index } })
                }
                else -> null
            }
        }

        private fun targets(slots: List<Int>, color: Int) = TerminalSolution(slots.map { Hint(it, color) }, slots)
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
