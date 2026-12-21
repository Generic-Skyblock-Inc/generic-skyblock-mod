package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.BlockInteractEvent
import dev.gsm.core.event.ChatDecorateEvent
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.EntityInteractEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.DungeonPuzzles.blocksWrongClicks
import dev.gsm.features.dungeons.DungeonPuzzles.doNowColor
import dev.gsm.features.dungeons.DungeonPuzzles.filledBoxes
import dev.gsm.features.dungeons.DungeonPuzzles.quizHighlight
import dev.gsm.features.dungeons.DungeonPuzzles.quizTimer
import dev.gsm.features.dungeons.DungeonPuzzles.solves
import dev.gsm.features.dungeons.DungeonPuzzles.weirdosChest
import dev.gsm.features.dungeons.DungeonPuzzles.weirdosTitle
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.stripFormatting
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.gizmos.TextGizmo
import net.minecraft.network.chat.Component
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.time.Instant

internal object NpcPuzzles {
    private const val WEIRDOS_RANGE = 24.0
    private const val WEIRDOS_CHEST_SEARCH = 10
    private const val WEIRDOS_FILL_ALPHA = 0x40
    private const val WRONG_WEIRDOS_COLOR = 0xFF5555
    private const val QUIZ_FILL_ALPHA = 0x50
    private const val QUIZ_IDENTIFY_INTERVAL = 10
    private const val QUIZ_ROOM = "Quiz"
    private const val STATUE_PREFIX = "[STATUE] Oruo the Omniscient:"

    private val quizOptions = linkedMapOf<Char, QuizOption>()
    private val oruoTimer = PuzzleSolvers.QuizTimer()
    private var pendingCorrectOptionLine: String? = null
    private var question: String? = null
    private var awaitingGlass = false
    private var weirdoFound = false
    private var weirdoName: String? = null
    private var weirdoChest: BlockPos? = null
    private var wrongWeirdoChests = emptyList<BlockPos>()
    private var quizAnswer: Char? = null
    private var quizRoom: RoomFrame? = null
    private var quizTile: RoomTile? = null
    private var quizTicks = 0
    private var run = -1
    private var puzzlesActive = false

    fun onServerTick() {
        if (!inPuzzleArea()) return
        oruoTimer.onServerTick()
    }

    fun timerLines(): List<HudLine> {
        if (!solves(PuzzleSolver.QUIZ) || !quizTimer.value || !oruoTimer.active || !inPuzzleArea()) return emptyList()
        return listOf(HudText.line("Quiz", oruoTimer.formattedSeconds(), HudText.WARN))
    }

    fun timerPreview(): List<HudLine> = listOf(HudText.line("Quiz", "7.0s", HudText.WARN))

    fun onBlockInteract(event: BlockInteractEvent) {
        if (event.hand != InteractionHand.MAIN_HAND || event.player.isShiftKeyDown) return
        if (isWrongQuizTarget(event.hit.blockPos, ySpan = 1)) {
            event.cancel()
            ClientFeedback.sendActionbar("blocked wrong quiz answer (sneak to bypass)")
        }
    }

    fun onEntityInteract(event: EntityInteractEvent) {
        if (event.hand != InteractionHand.MAIN_HAND || event.player.isShiftKeyDown) return
        if (isWrongQuizTarget(event.entity.blockPosition(), ySpan = 2)) {
            event.cancel()
            ClientFeedback.sendActionbar("blocked wrong quiz answer (sneak to bypass)")
        }
    }

    private fun isWrongQuizTarget(pos: BlockPos, ySpan: Int): Boolean {
        if (!blocksWrongClicks(PuzzleSolver.QUIZ) || !inPuzzleArea() || run != DungeonState.run) return false
        val correct = quizAnswer ?: return false
        val room = quizRoom ?: return false
        for (letter in PuzzleSolvers.quizAnswerLetters) {
            if (letter == correct) continue
            val block = PuzzleSolvers.quizAnswerBlock(letter)?.let(room::real) ?: continue
            if (kotlin.math.abs(pos.x - block.x) <= 1 && kotlin.math.abs(pos.z - block.z) <= 1 && pos.y in block.y..block.y + ySpan) {
                return true
            }
        }
        return false
    }

    fun onChatDecorate(event: ChatDecorateEvent) {
        val target = pendingCorrectOptionLine ?: return
        if (!solves(PuzzleSolver.QUIZ) || !quizHighlight.value) return
        if (event.clean.trim() != target) return
        pendingCorrectOptionLine = null
        event.component = Component.literal(event.clean)
            .withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
            .append(Component.literal(" [ANSWER]").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
    }

    fun onTick(event: ClientTickEvent) {
        syncRun()
        val player = event.client.player ?: return
        val level = event.client.level ?: return
        if (!inPuzzleArea()) return
        val tile = RoomTile.at(player.blockX, player.blockZ)
        if (weirdoChest == null) {
            weirdoName?.let { name ->
                val chest = findWeirdoChest(event.client, name)
                if (chest != null) {
                    weirdoChest = chest
                    wrongWeirdoChests = findWrongWeirdoChests(level, chest)
                }
            }
        }
        if ((quizAnswer != null || oruoTimer.active) && quizRoom == null && quizTicks++ % QUIZ_IDENTIFY_INTERVAL == 0) {
            quizRoom = findQuizRoom(level, player)
            if (quizRoom != null) quizTile = tile
        }
    }

    fun render(event: WorldRenderEvent) {
        if (!inPuzzleArea() || run != DungeonState.run) return
        val player = Minecraft.getInstance().player ?: return
        val tile = RoomTile.at(player.blockX, player.blockZ)
        val chest = weirdoChest?.takeIf { solves(PuzzleSolver.THREE_WEIRDOS) && weirdosChest.value }
            ?.takeIf { RoomTile.at(it.x, it.z) == tile }
        val answer = quizAnswerBlock()?.takeIf { quizTile == tile }
        val timerPos = quizRoom?.takeIf { solves(PuzzleSolver.QUIZ) && quizTimer.value && oruoTimer.active && quizTile == tile }
            ?.real(RoomPos(15, 72, 9))
        if (chest == null && answer == null && timerPos == null) return
        WorldRenderUtil.drawGizmos(event.context) {
            if (chest != null) {
                val stroke = ARGB.opaque(doNowColor.value)
                WorldRenderUtil.emitBlockBox(this, chest.x, chest.y, chest.z, stroke, if (filledBoxes.value) ARGB.color(WEIRDOS_FILL_ALPHA, stroke) else 0)
                val wrongStroke = ARGB.opaque(WRONG_WEIRDOS_COLOR)
                val wrongFill = if (filledBoxes.value) ARGB.color(WEIRDOS_FILL_ALPHA, wrongStroke) else 0
                for (wrong in wrongWeirdoChests) {
                    WorldRenderUtil.emitBlockBox(this, wrong.x, wrong.y, wrong.z, wrongStroke, wrongFill)
                }
            }
            if (answer != null) {
                val stroke = ARGB.opaque(doNowColor.value)
                WorldRenderUtil.emitBlockBox(this, answer.x, answer.y, answer.z, stroke, if (filledBoxes.value) ARGB.color(QUIZ_FILL_ALPHA, stroke) else 0)
            }
            if (timerPos != null) {
                val style = TextGizmo.Style.forColorAndCentered(0xFFFFFF55.toInt()).withScale(1.2f)
                addText(Vec3(timerPos.x + 0.5, timerPos.y + 0.5, timerPos.z + 0.5), "Quiz: ${oruoTimer.formattedSeconds()}", style)
            }
        }
    }

    fun onChat(event: ChatMessageEvent) {
        if (event.actionbar || !inPuzzleArea()) return
        syncRun()
        val line = stripFormatting(event.plain).trim()
        if (solves(PuzzleSolver.THREE_WEIRDOS) && !weirdoFound) {
            PuzzleSolvers.threeWeirdos(line)?.let { name ->
                weirdoFound = true
                weirdoName = name
                ClientFeedback.sendClientMessage("three weirdos: open ${name}s chest")
                if (weirdosTitle.value) ClientFeedback.sendTitle(name, "Open this chest", ChatFormatting.GREEN)
            }
        }
        if (!solves(PuzzleSolver.QUIZ)) return
        oruoTimer.onChat(line)
        val now = Instant.now().epochSecond
        val quizLine = line.removePrefix(STATUE_PREFIX).trim()
        val wrappedGlass = quizLine == "glass?"
        if (line.startsWith(STATUE_PREFIX)) quizAnswer = null
        if (line.startsWith(STATUE_PREFIX) && quizLine.endsWith("sells stained")) {
            awaitingGlass = true
            question = null
            quizOptions.clear()
            return
        }
        val canUseGlass = awaitingGlass || line.startsWith(STATUE_PREFIX)
        if (wrappedGlass || line.startsWith(STATUE_PREFIX)) awaitingGlass = false
        if ((!wrappedGlass || canUseGlass) && PuzzleSolvers.knowsQuizQuestion(quizLine, now)) {
            question = quizLine
            quizOptions.clear()
            quizAnswer = null
            return
        }
        if (line.startsWith(STATUE_PREFIX)) {
            question = null
            quizOptions.clear()
        }
        val currentQuestion = question ?: return
        val option = PuzzleSolvers.quizOption(line) ?: return
        if (PuzzleSolvers.isCorrectQuizOption(currentQuestion, option, now) &&
            quizOptions.values.none { PuzzleSolvers.isCorrectQuizOption(currentQuestion, it, now) }
        ) {
            pendingCorrectOptionLine = line
        }
        quizOptions[option.letter] = option
        if (quizOptions.size != 3) return
        PuzzleSolvers.quizAnswer(currentQuestion, quizOptions.values, now)?.let {
            ClientFeedback.sendClientMessage("quiz: ${it.letter}) ${it.text}")
            quizAnswer = it.letter
        }
        question = null
        quizOptions.clear()
    }

    fun clear() {
        awaitingGlass = false
        question = null
        quizOptions.clear()
        oruoTimer.clear()
        pendingCorrectOptionLine = null
        weirdoFound = false
        weirdoName = null
        weirdoChest = null
        wrongWeirdoChests = emptyList()
        quizAnswer = null
        quizRoom = null
        quizTile = null
        quizTicks = 0
    }

    private fun quizAnswerBlock(): RoomPos? {
        if (!solves(PuzzleSolver.QUIZ) || !quizHighlight.value) return null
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
            .map(BlockPos::immutable)
            .filter { level.getBlockState(it).`is`(Blocks.CHEST) }
            .minByOrNull { it.distToCenterSqr(npc.x, npc.y, npc.z) }
    }

    private fun findWrongWeirdoChests(level: ClientLevel, correct: BlockPos): List<BlockPos> {
        val tile = RoomTile.at(correct.x, correct.z)
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, AABB(correct).inflate(WEIRDOS_CHEST_SEARCH.toDouble())) {
            it.hasCustomName()
        }
        return BlockPos.betweenClosed(
            correct.offset(-WEIRDOS_CHEST_SEARCH, -1, -WEIRDOS_CHEST_SEARCH),
            correct.offset(WEIRDOS_CHEST_SEARCH, 1, WEIRDOS_CHEST_SEARCH),
        )
            .map(BlockPos::immutable)
            .filter { pos ->
                pos != correct &&
                    RoomTile.at(pos.x, pos.z) == tile &&
                    level.getBlockState(pos).`is`(Blocks.CHEST) &&
                    stands.any { stand -> pos.distToCenterSqr(stand.x, stand.y, stand.z) <= 12.25 }
            }
    }

    private fun syncRun() {
        val active = inPuzzleArea()
        if (run != DungeonState.run || puzzlesActive && !active) clear()
        run = DungeonState.run
        puzzlesActive = active
    }

    private fun inPuzzleArea(): Boolean = GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS &&
        !DungeonState.runFinished && DungeonState.progress?.bossEntered != true
}
