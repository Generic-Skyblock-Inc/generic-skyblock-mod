package dev.gsm.features.general

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.DungeonBoardRevision
import dev.gsm.features.dungeons.DungeonSlotAnalysis
import dev.gsm.features.dungeons.itemPath
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack

@GsmFeature
internal object ExperimentSolvers : Feature(
    "experiment_solvers", "Experiment Solvers", "highlights the next chronomatron and ultrasequencer click", Category.GENERAL,
    setOf(SkyBlockIsland.PRIVATE_ISLAND),
) {
    private const val NEXT_CLICK_COLOR = 0x72DDB3
    private val experimentTitle = Regex("""(Chronomatron|Ultrasequencer) \([^)]+\)""")
    private var experimentScreen: AbstractContainerScreen<*>? = null
    private var experiment: ExperimentSession? = null

    init {
        listen<ClientTickEvent>(GsmMod.events) {
            val screen = it.client.gui.screen() as? AbstractContainerScreen<*>
            val session = sessionFor(screen)
            if (screen != null && session != null) session.observe(screen.chestSlots(), screen.menu.stateId, nowMs())
        }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            if (event.screen !== experimentScreen) return@listen
            val index = experiment?.nextSlot ?: return@listen
            val slot = event.screen.chestSlots().getOrNull(index) ?: return@listen
            event.highlightSlot(slot, NEXT_CLICK_COLOR)
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && experimentTitle.matches(screen.title.string)) {
                var clickSlot: Slot? = null
                ScreenMouseEvents.beforeMouseClick(screen).register { _, click ->
                    clickSlot = null
                    if (!enabled ||
                        (click.button() != InputConstants.MOUSE_BUTTON_LEFT && click.button() != InputConstants.MOUSE_BUTTON_RIGHT)
                    ) return@register
                    val session = sessionFor(screen) ?: return@register
                    val slots = screen.chestSlots()
                    session.observe(slots, screen.menu.stateId, nowMs())
                    val slot = session.nextSlot?.let(slots::getOrNull) ?: return@register
                    val x = click.x() - slotScreenX(screen, slot)
                    val y = click.y() - slotScreenY(screen, slot)
                    if (slot.isActive && x >= 0 && x < 16 && y >= 0 && y < 16) {
                        clickSlot = slot
                        session.prepareClick(slot, screen.menu.stateId, nowMs())
                    }
                }
                ScreenMouseEvents.afterMouseClick(screen).register { _, _, consumed ->
                    val slot = clickSlot
                    clickSlot = null
                    if (slot != null) experiment?.finishClick(slot.item, consumed)
                    consumed
                }
            }
        }
    }

    override fun onDisable() = clear()

    private fun sessionFor(screen: AbstractContainerScreen<*>?): ExperimentSession? {
        if (screen !== experimentScreen) {
            experimentScreen = screen
            val title = screen?.title?.string?.let(experimentTitle::matchEntire)
            experiment = title?.let { ExperimentSession(chronomatron = it.groupValues[1] == "Chronomatron") }
        }
        return experiment
    }

    private fun clear() {
        experimentScreen = null
        experiment = null
    }
}

data class NumberedExperimentSlot(val index: Int, val number: Int)

internal object ExperimentBoard {
    private val chronoMaterials = listOf("_terracotta", "_stained_glass", "_stained_glass_pane")

    fun numberedSlot(index: Int, hoverName: String): NumberedExperimentSlot? =
        stripFormatting(hoverName).trim().toIntOrNull()?.takeIf { it in 1..36 }
            ?.let { NumberedExperimentSlot(index, it) }

    fun ultrasequencer(slots: Collection<NumberedExperimentSlot>): List<Int> {
        val sorted = slots.sortedBy(NumberedExperimentSlot::number)
        if (sorted.withIndex().any { (index, slot) -> slot.number != index + 1 }) return emptyList()
        return sorted.map(NumberedExperimentSlot::index)
    }

    fun chronomatronColor(item: String): String? =
        chronoMaterials.firstOrNull(item::endsWith)?.let { item.removeSuffix(it).takeIf(String::isNotEmpty) }
}

internal enum class ExperimentPhase { REMEMBER, REPLAY, INACTIVE }

internal class ExperimentPattern(private val chronomatron: Boolean) {
    private var phase = ExperimentPhase.INACTIVE
    private val colors = mutableListOf<String>()
    private var previousColors = emptyList<String>()
    private var lastFlash: String? = null
    private var replayBoard = emptyMap<String, Int>()
    private var numbered = emptyList<Int>()
    private var expectedNumbers = 0
    private var played = 0

    val nextSlot: Int?
        get() = if (phase != ExperimentPhase.REPLAY) null else {
            if (chronomatron) colors.getOrNull(played)?.let(replayBoard::get) else numbered.getOrNull(played)
        }

    fun observe(
        nextPhase: ExperimentPhase,
        flash: String? = null,
        numbers: List<NumberedExperimentSlot> = emptyList(),
        board: Map<String, Int> = emptyMap(),
    ) {
        if (nextPhase != phase) {
            when (nextPhase) {
                ExperimentPhase.INACTIVE -> {
                    colors.clear()
                    previousColors = emptyList()
                    numbered = emptyList()
                    expectedNumbers = 0
                }
                ExperimentPhase.REMEMBER -> {
                    previousColors = colors.toList()
                    colors.clear()
                    expectedNumbers = if (numbered.isEmpty()) 0 else numbered.size + 1
                    numbered = emptyList()
                }
                ExperimentPhase.REPLAY -> {
                    if (phase != ExperimentPhase.REMEMBER ||
                        previousColors.isNotEmpty() &&
                        (colors.size != previousColors.size + 1 || colors.take(previousColors.size) != previousColors)
                    ) colors.clear()
                    if (phase != ExperimentPhase.REMEMBER || numbered.size < expectedNumbers) numbered = emptyList()
                    played = 0
                }
            }
            phase = nextPhase
            lastFlash = null
        }
        if (phase == ExperimentPhase.REPLAY) replayBoard = board
        if (phase != ExperimentPhase.REMEMBER) return
        if (chronomatron) {
            if (flash != null && flash != lastFlash) colors.add(flash)
            lastFlash = flash
        } else {
            expectedNumbers = maxOf(expectedNumbers, numbers.maxOfOrNull(NumberedExperimentSlot::number) ?: 0)
            val shown = ExperimentBoard.ultrasequencer(numbers)
            if (shown.size >= expectedNumbers) numbered = shown
        }
    }

    fun played(slot: Int) {
        if (nextSlot == slot) played++
    }
}

internal class ExperimentSession(private val chronomatron: Boolean) {
    private val pattern = ExperimentPattern(chronomatron)
    private val board = DungeonBoardRevision()
    private val instruction = DungeonSlotAnalysis { stack ->
        val name = if (stack.isEmpty) "" else stack.hoverName.string
        when {
            name == "Remember the pattern!" -> ExperimentPhase.REMEMBER
            name.startsWith("Timer: ") -> ExperimentPhase.REPLAY
            else -> ExperimentPhase.INACTIVE
        }
    }
    private var phase = ExperimentPhase.INACTIVE
    private var pendingClick: ReplayClick? = null

    val nextSlot: Int? get() = pattern.nextSlot

    fun observe(slots: List<Slot>, stateId: Int, now: Long) {
        val nextPhase = slots.getOrNull(49)?.let(instruction::forSlot) ?: ExperimentPhase.INACTIVE
        if (nextPhase == ExperimentPhase.REPLAY) confirmClick(slots, stateId, now) else pendingClick = null
        if (pendingClick != null) return
        val tiles = if (nextPhase == ExperimentPhase.INACTIVE) emptyList() else slots.subList(9, 45)
        val boardChanged = board.update(tiles)
        if (nextPhase == phase && !boardChanged) return
        phase = nextPhase
        when {
            phase == ExperimentPhase.INACTIVE -> pattern.observe(phase)
            chronomatron -> observeColors(tiles)
            phase == ExperimentPhase.REMEMBER -> pattern.observe(phase, numbers = tiles.mapNotNull { slot ->
                val item = slot.item
                if (item.isEmpty) null else ExperimentBoard.numberedSlot(slot.index, item.hoverName.string)
            })
            else -> pattern.observe(phase)
        }
    }

    fun prepareClick(slot: Slot, stateId: Int, now: Long) {
        if (slot.index != nextSlot) return
        pendingClick = ReplayClick(slot.index, slot.item.copy(), stateId, now)
    }

    fun finishClick(predictedItem: ItemStack, consumed: Boolean) {
        if (consumed) pendingClick?.predictedItem = predictedItem else pendingClick = null
    }

    private fun confirmClick(slots: List<Slot>, stateId: Int, now: Long) {
        val click = pendingClick ?: return
        if (now - click.at >= ACK_WINDOW_MS || click.index != nextSlot) {
            pendingClick = null
            return
        }
        val item = slots.getOrNull(click.index)?.item ?: return
        val predictedItem = click.predictedItem ?: return
        if (stateId == click.stateId || item === predictedItem || ItemStack.matches(item, click.previousItem)) return
        pattern.played(click.index)
        pendingClick = null
    }

    private fun observeColors(tiles: List<Slot>) {
        val colored = tiles.mapNotNull { slot ->
            if (!slot.hasItem()) return@mapNotNull null
            val key = itemPath(slot.item)
            ExperimentBoard.chronomatronColor(key)?.let { Triple(it, slot, key) }
        }
        if (phase == ExperimentPhase.REMEMBER) {
            val flash = colored.asSequence().filter { (_, slot, key) ->
                key.endsWith("_terracotta") || slot.item.hasFoil()
            }.map { it.first }.distinct().singleOrNull()
            pattern.observe(phase, flash = flash)
        } else {
            val replay = colored.groupBy { it.first }.mapNotNull { (color, tiles) ->
                tiles.singleOrNull()?.let { color to it.second.index }
            }.toMap()
            pattern.observe(phase, board = replay)
        }
    }

    private data class ReplayClick(
        val index: Int,
        val previousItem: ItemStack,
        val stateId: Int,
        val at: Long,
        var predictedItem: ItemStack? = null,
    )

    private companion object {
        const val ACK_WINDOW_MS = 2_000L
    }
}
