package dev.gsm.features.dungeons

import com.mojang.blaze3d.platform.InputConstants
import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ContainerRenderEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.chestSlots
import dev.gsm.util.highlightSlot
import dev.gsm.util.nowMs
import dev.gsm.util.slotScreenX
import dev.gsm.util.slotScreenY
import dev.gsm.util.stripFormatting
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.util.ARGB
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Blocks
import java.time.Instant

@GsmFeature
internal object PuzzleSolver : Feature(
    "puzzle_solvers", "Puzzle Solvers", "puzzle answers and experiment hints", Category.DUNGEONS,
    islands = emptySet(),
) {
    private val weirdos = toggle("three_weirdos", "three weirdos", true)
    private val weirdosTitle = toggle("weirdos_title", "three weirdos title")
    private val weirdosChest = toggle("weirdos_chest", "highlight weirdos chest", true)
    private val weirdosColor = color("weirdos_color", "weirdos chest color", 0x55FF55)
    private val quiz = toggle("quiz", "dungeon quiz", true)
    private val quizHighlight = toggle("quiz_highlight", "highlight quiz answer", true)
    private val quizColor = color("quiz_color", "quiz answer color", 0x55FF55)
    private val experiments = toggle("experiments", "experimentation table", true)

    private val experimentTitle = Regex("""(Chronomatron|Ultrasequencer) \([^)]+\)""")
    private val statuePrefix = "[STATUE] Oruo the Omniscient:"
    private val quizOptions = linkedMapOf<Char, QuizOption>()
    private var question: String? = null
    private var awaitingGlass = false
    private var weirdoFound = false
    private var weirdoName: String? = null
    private var weirdoChest: BlockPos? = null
    private var quizAnswer: Char? = null
    private var quizRoom: RoomFrame? = null
    private var quizTile: RoomTile? = null
    private var quizTicks = 0
    private var run = -1
    private var puzzlesActive = false

    private var experimentScreen: AbstractContainerScreen<*>? = null
    private var experiment: ExperimentSession? = null

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events) {
            syncRun()
            val player = it.client.player
            val level = it.client.level
            if (inPuzzleArea() && player != null && level != null) {
                val tile = RoomTile.at(player.blockX, player.blockZ)
                if (weirdoChest == null) weirdoName?.let { name -> weirdoChest = findWeirdoChest(it.client, name) }
                if (quizAnswer != null && quizRoom == null && quizTicks++ % QUIZ_IDENTIFY_INTERVAL == 0) {
                    quizRoom = findQuizRoom(level, player)
                    if (quizRoom != null) quizTile = tile
                }
            }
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
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            if (!inPuzzleArea() || run != DungeonState.run) return@listen
            val player = Minecraft.getInstance().player ?: return@listen
            val tile = RoomTile.at(player.blockX, player.blockZ)
            val chest = weirdoChest?.takeIf { weirdos.value && weirdosChest.value }
                ?.takeIf { RoomTile.at(it.x, it.z) == tile }
            val answer = quizAnswerBlock()?.takeIf { quizTile == tile }
            if (chest == null && answer == null) return@listen
            WorldRenderUtil.drawGizmos(event.context) {
                if (chest != null) {
                    val stroke = ARGB.opaque(weirdosColor.value)
                    WorldRenderUtil.emitBlockBox(this, chest.x, chest.y, chest.z, stroke, ARGB.color(WEIRDOS_FILL_ALPHA, stroke))
                }
                if (answer != null) {
                    val stroke = ARGB.opaque(quizColor.value)
                    WorldRenderUtil.emitBlockBox(this, answer.x, answer.y, answer.z, stroke, ARGB.color(QUIZ_FILL_ALPHA, stroke))
                }
            }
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
        if (event.actionbar || !inPuzzleArea()) return
        syncRun()
        val line = stripFormatting(event.plain).trim()
        if (weirdos.value && !weirdoFound) {
            PuzzleSolvers.threeWeirdos(line)?.let { name ->
                weirdoFound = true
                weirdoName = name
                ClientFeedback.sendClientMessage("three weirdos: open ${name}s chest")
                if (weirdosTitle.value) ClientFeedback.sendTitle(name, "Open this chest")
            }
        }
        if (!quiz.value) return
        val now = Instant.now().epochSecond
        val quizLine = line.removePrefix(statuePrefix).trim()
        val wrappedGlass = quizLine == "glass?"
        if (line.startsWith(statuePrefix)) quizAnswer = null
        if (line.startsWith(statuePrefix) && quizLine.endsWith("sells stained")) {
            awaitingGlass = true
            question = null
            quizOptions.clear()
            return
        }
        val canUseGlass = awaitingGlass || line.startsWith(statuePrefix)
        if (wrappedGlass || line.startsWith(statuePrefix)) awaitingGlass = false
        if ((!wrappedGlass || canUseGlass) && PuzzleSolvers.knowsQuizQuestion(quizLine, now)) {
            question = quizLine
            quizOptions.clear()
            quizAnswer = null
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
            ClientFeedback.sendClientMessage("quiz: ${it.letter}) ${it.text}")
            quizAnswer = it.letter
        }
        question = null
        quizOptions.clear()
    }

    private fun quizAnswerBlock(): RoomPos? {
        if (!quiz.value || !quizHighlight.value) return null
        val letter = quizAnswer ?: return null
        val room = quizRoom ?: return null
        return PuzzleSolvers.quizAnswerBlock(letter)?.let(room::real)
    }

    private fun findQuizRoom(level: ClientLevel, player: LocalPlayer): RoomFrame? {
        val tile = RoomTile.at(player.blockX, player.blockZ)
        val core = RoomIdentity.roomCore { y ->
            BuiltInRegistries.BLOCK.getKey(level.getBlockState(BlockPos(tile.centerX, y, tile.centerZ)).block).toString()
        }
        val roofY = core.highestY ?: return null
        if (DungeonRoomCatalog.bundled[core.hash]?.name != QUIZ_ROOM) return null
        return RoomIdentity.roomFrame(tile.centerX, tile.centerZ, roofY) {
            level.getBlockState(BlockPos(it.x, it.y, it.z)).`is`(Blocks.DYED_TERRACOTTA.blue())
        }
    }

    private fun findWeirdoChest(client: Minecraft, name: String): BlockPos? {
        val level = client.level ?: return null
        val player = client.player ?: return null
        val npc = level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(WEIRDOS_RANGE)) {
            it.hasCustomName() && stripFormatting(it.name.string).trim() == name
        }.minByOrNull { it.distanceToSqr(player) } ?: return null
        val origin = npc.blockPosition()
        return BlockPos.betweenClosed(origin.offset(-2, -1, -2), origin.offset(2, 1, 2))
            .filter { level.getBlockState(it).`is`(Blocks.CHEST) }
            .minByOrNull { it.distToCenterSqr(npc.x, npc.y, npc.z) }
            ?.immutable()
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
        weirdoName = null
        weirdoChest = null
        quizAnswer = null
        quizRoom = null
        quizTile = null
        quizTicks = 0
    }

    private fun syncRun() {
        val active = inPuzzleArea()
        if (run != DungeonState.run || puzzlesActive && !active) clearPuzzles()
        run = DungeonState.run
        puzzlesActive = active
    }

    private fun inPuzzleArea(): Boolean = GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS &&
        !DungeonState.runFinished && DungeonState.progress?.bossEntered != true

    private fun clearExperiment() {
        experimentScreen = null
        experiment = null
    }
}


private const val WEIRDOS_RANGE = 24.0
private const val WEIRDOS_FILL_ALPHA = 0x40
private const val QUIZ_FILL_ALPHA = 0x50
private const val QUIZ_IDENTIFY_INTERVAL = 10
private const val QUIZ_ROOM = "Quiz"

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
