package dev.gsm.features.dungeons

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ClientFeedback
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import java.time.Instant

internal object PuzzleSolver : Feature(
    "puzzle_solvers", "Puzzle Solvers", "puzzle answers and experiment hints", Category.DUNGEONS,
    islands = emptySet(),
) {
    private val weirdos = toggle("three_weirdos", "Three Weirdos", true)
    private val weirdosTitle = toggle("weirdos_title", "Three Weirdos title")
    private val quiz = toggle("quiz", "Dungeon Quiz", true)
    private val experiments = toggle("experiments", "Experimentation Table", true)

    private val experimentTitle = Regex("""(Chronomatron|Ultrasequencer) \([^)]+\)""")
    private val statuePrefix = "[STATUE] Oruo the Omniscient:"
    private val quizOptions = linkedMapOf<Char, QuizOption>()
    private var question: String? = null
    private var awaitingGlass = false
    private var weirdoFound = false
    private var run = -1

    private var experimentScreen: AbstractContainerScreen<*>? = null
    private var experiment: ExperimentSession? = null

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events) {
            val screen = it.client.gui.screen() as? AbstractContainerScreen<*>
            val session = sessionFor(screen)
            if (screen != null && session != null) session.observe(screen.chestSlots(), screen.menu.stateId, nowMs())
        }
        listen<ContainerRenderEvent>(GsmMod.events) { event ->
            if (!experiments.value || event.screen !== experimentScreen) return@listen
            val index = experiment?.nextSlot ?: return@listen
            val slot = event.screen.chestSlots().getOrNull(index) ?: return@listen
            event.highlightSlot(slot, 0x72DDB3)
        }
        GsmMod.events.subscribe<WorldChangeEvent> {
            clearPuzzles()
            clearExperiment()
        }
        ScreenEvents.AFTER_INIT.register { _, screen, _, _ ->
            if (screen is AbstractContainerScreen<*> && experimentTitle.matches(screen.title.string)) {
                var clickSlot: Slot? = null
                ScreenMouseEvents.beforeMouseClick(screen).register { _, click ->
                    clickSlot = null
                    if (!enabled || !experiments.value ||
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

    override fun onDisable() {
        clearPuzzles()
        clearExperiment()
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || GsmMod.skyBlock.island != SkyBlockIsland.CATACOMBS) return
        if (run != DungeonState.run) {
            run = DungeonState.run
            clearPuzzles()
        }
        val line = event.plain.trim()
        if (weirdos.value && !weirdoFound) {
            PuzzleSolvers.threeWeirdos(line)?.let { name ->
                weirdoFound = true
                ClientFeedback.sendClientMessage("Three Weirdos: open ${name}'s chest")
                if (weirdosTitle.value) ClientFeedback.sendTitle(name, "Open this chest")
            }
        }
        if (!quiz.value) return
        val now = Instant.now().epochSecond
        val quizLine = line.removePrefix(statuePrefix).trim()
        val wrappedGlass = quizLine == "glass?"
        if (line.startsWith(statuePrefix) && quizLine.endsWith("sells stained")) {
            awaitingGlass = true
            question = null
            quizOptions.clear()
            return
        }
        val canUseGlass = awaitingGlass || line.startsWith(statuePrefix)
        awaitingGlass = false
        if ((!wrappedGlass || canUseGlass) && PuzzleSolvers.knowsQuizQuestion(quizLine, now)) {
            question = quizLine
            quizOptions.clear()
            return
        }
        if (line.startsWith(statuePrefix)) {
            question = null
            quizOptions.clear()
        }
        val currentQuestion = question ?: return
        val option = PuzzleSolvers.quizOption(line) ?: return
        quizOptions[option.letter] = option
        if (quizOptions.size != 3) return
        PuzzleSolvers.quizAnswer(currentQuestion, quizOptions.values, now)?.let {
            ClientFeedback.sendClientMessage("Quiz: ${it.letter}) ${it.text}")
        }
        question = null
        quizOptions.clear()
    }

    private fun sessionFor(screen: AbstractContainerScreen<*>?): ExperimentSession? {
        if (!experiments.value) {
            clearExperiment()
            return null
        }
        if (screen !== experimentScreen) {
            experimentScreen = screen
            val title = screen?.title?.string?.let(experimentTitle::matchEntire)
            experiment = title?.let { ExperimentSession(chronomatron = it.groupValues[1] == "Chronomatron") }
        }
        return experiment
    }

    private fun clearPuzzles() {
        awaitingGlass = false
        question = null
        quizOptions.clear()
        weirdoFound = false
    }

    private fun clearExperiment() {
        experimentScreen = null
        experiment = null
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
                if (item.isEmpty) null else PuzzleSolvers.numberedSlot(slot.index, item.hoverName.string)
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
            PuzzleSolvers.chronomatronColor(key)?.let { Triple(it, slot, key) }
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
