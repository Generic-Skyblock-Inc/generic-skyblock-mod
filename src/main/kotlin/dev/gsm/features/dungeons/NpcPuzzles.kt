package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.dungeons.DungeonPuzzles.quiz
import dev.gsm.features.dungeons.DungeonPuzzles.quizColor
import dev.gsm.features.dungeons.DungeonPuzzles.quizHighlight
import dev.gsm.features.dungeons.DungeonPuzzles.weirdos
import dev.gsm.features.dungeons.DungeonPuzzles.weirdosChest
import dev.gsm.features.dungeons.DungeonPuzzles.weirdosColor
import dev.gsm.features.dungeons.DungeonPuzzles.weirdosTitle
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.stripFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.util.ARGB
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.level.block.Blocks
import java.time.Instant

internal object NpcPuzzles {
    private const val WEIRDOS_RANGE = 24.0
    private const val WEIRDOS_FILL_ALPHA = 0x40
    private const val QUIZ_FILL_ALPHA = 0x50
    private const val QUIZ_IDENTIFY_INTERVAL = 10
    private const val QUIZ_ROOM = "Quiz"
    private const val STATUE_PREFIX = "[STATUE] Oruo the Omniscient:"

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

    fun onTick(event: ClientTickEvent) {
        syncRun()
        val player = event.client.player ?: return
        val level = event.client.level ?: return
        if (!inPuzzleArea()) return
        val tile = RoomTile.at(player.blockX, player.blockZ)
        if (weirdoChest == null) weirdoName?.let { name -> weirdoChest = findWeirdoChest(event.client, name) }
        if (quizAnswer != null && quizRoom == null && quizTicks++ % QUIZ_IDENTIFY_INTERVAL == 0) {
            quizRoom = findQuizRoom(level, player)
            if (quizRoom != null) quizTile = tile
        }
    }

    fun render(event: WorldRenderEvent) {
        if (!inPuzzleArea() || run != DungeonState.run) return
        val player = Minecraft.getInstance().player ?: return
        val tile = RoomTile.at(player.blockX, player.blockZ)
        val chest = weirdoChest?.takeIf { weirdos.value && weirdosChest.value }
            ?.takeIf { RoomTile.at(it.x, it.z) == tile }
        val answer = quizAnswerBlock()?.takeIf { quizTile == tile }
        if (chest == null && answer == null) return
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

    fun onChat(event: ChatMessageEvent) {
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
        weirdoFound = false
        weirdoName = null
        weirdoChest = null
        quizAnswer = null
        quizRoom = null
        quizTile = null
        quizTicks = 0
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

    private fun syncRun() {
        val active = inPuzzleArea()
        if (run != DungeonState.run || puzzlesActive && !active) clear()
        run = DungeonState.run
        puzzlesActive = active
    }

    private fun inPuzzleArea(): Boolean = GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS &&
        !DungeonState.runFinished && DungeonState.progress?.bossEntered != true
}
