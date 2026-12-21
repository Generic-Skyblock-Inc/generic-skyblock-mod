package dev.gsm.features.events

import dev.gsm.GsmMod
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudSpan
import dev.gsm.ui.hud.HudText
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import dev.gsm.util.nowMs
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.gizmos.TextGizmo
import net.minecraft.util.ARGB
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.zombie.Zombie
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.Locale

@GsmFeature
internal object Carnival : Feature(
    "carnival", "Carnival", "zombie shootout and fruit digging helpers", Category.EVENTS,
    islands = setOf(SkyBlockIsland.HUB), defaultEnabled = true,
) {
    private val shootoutHighlight = group("Zombie Shootout") { toggle("shootout_highlight", "Highlight Zombies", true) }
    private val shootoutTimers = group("Zombie Shootout") { toggle("shootout_timers", "Zombie Timers", true) }
    private val shootoutHighestOnly = group("Zombie Shootout") {
        toggle("shootout_highest_only", "Only Best Zombies") { shootoutHighlight.value || shootoutTimers.value }
    }
    private val fruitSolver = group("Fruit Digging") { toggle("fruit_solver", "Fruit Digging Solver", true) }
    private val fruitHud = group("Fruit Digging") {
        hud("fruit_digging_hud", "Fruit Digging", HudBounds(x = 8f, y = 8f),
            listOf("dig: C4, 12% bomb", "left: mango 10, apple 8"), toggle = fruitSolver)
    }

    private data class Target(val zombie: Zombie, val type: CarnivalLogic.ZombieType, val seenAt: Long)

    private var game: CarnivalLogic.Game? = null
    private var targets = emptyList<Target>()
    private val firstSeen = mutableMapOf<Int, Long>()
    private var board = FruitDiggingBoard()
    private var sand = BooleanArray(0)
    private var recommendation: FruitDiggingBoard.Recommendation? = null
    private var boardDirty = false
    private var ticks = 0

    init {
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { endGame() }
        HudManager.registerLineHud(this, fruitHud, preview = ::fruitPreviewLines, lines = ::fruitLines)
    }

    override fun onDisable() = endGame()

    private fun endGame() {
        game = null
        targets = emptyList()
        firstSeen.clear()
        board = FruitDiggingBoard()
        sand = BooleanArray(0)
        recommendation = null
        boardDirty = false
        ticks = 0
    }

    private fun onChat(event: ChatMessageEvent) {
        if (event.actionbar) return
        CarnivalLogic.gameStarted(event.plain)?.let { started ->
            endGame()
            game = started
            boardDirty = started == CarnivalLogic.Game.FRUIT_DIGGING
            return
        }
        if (CarnivalLogic.gameEnded(event.plain) == game && game != null) {
            endGame()
            return
        }
        if (game == CarnivalLogic.Game.FRUIT_DIGGING && board.chat(event.plain)) boardDirty = true
    }

    private fun onTick(event: ClientTickEvent) {
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        val now = nowMs()
        when (game) {
            CarnivalLogic.Game.ZOMBIE_SHOOTOUT -> if (++ticks % SCAN_TICKS == 0) scanZombies(level, player, now)
            CarnivalLogic.Game.FRUIT_DIGGING -> if (fruitSolver.value) updateBoard(level, player)
            null -> Unit
        }
    }

    private fun scanZombies(level: ClientLevel, player: LocalPlayer, now: Long) {
        if (!shootoutHighlight.value && !shootoutTimers.value) {
            targets = emptyList()
            return
        }
        val found = level.getEntitiesOfClass(Zombie::class.java, player.boundingBox.inflate(SHOOTOUT_RANGE)) { it.isAlive }
            .mapNotNull { zombie ->
                val type = zombieType(zombie) ?: return@mapNotNull null
                Target(zombie, type, firstSeen.getOrPut(zombie.id) { now })
            }
        firstSeen.keys.retainAll(found.mapTo(HashSet()) { it.zombie.id })
        val visible = found.filter { player.hasLineOfSight(it.zombie) }
        val best = visible.maxOfOrNull { it.type.points }
        targets = if (shootoutHighestOnly.value) visible.filter { it.type.points == best } else visible
    }

    private fun zombieType(zombie: Zombie): CarnivalLogic.ZombieType? {
        val helmet = zombie.getItemBySlot(EquipmentSlot.HEAD)
        return when {
            helmet.`is`(Items.LEATHER_HELMET) -> CarnivalLogic.ZombieType.LEATHER
            helmet.`is`(Items.IRON_HELMET) -> CarnivalLogic.ZombieType.IRON
            helmet.`is`(Items.GOLDEN_HELMET) -> CarnivalLogic.ZombieType.GOLD
            helmet.`is`(Items.DIAMOND_HELMET) -> CarnivalLogic.ZombieType.DIAMOND
            else -> null
        }
    }

    private fun updateBoard(level: ClientLevel, player: LocalPlayer) {
        val size = FruitDiggingBoard.SIZE
        if (!level.isLoaded(cellPos(0)) || !level.isLoaded(cellPos(size * size - 1))) return
        val current = BooleanArray(size * size) { cell -> level.getBlockState(cellPos(cell)).`is`(Blocks.SAND) }
        if (sand.isEmpty()) {
            current.forEachIndexed { cell, isSand -> if (!isSand) board.destroyed(cell) }
        } else {
            for (cell in current.indices) {
                if (!sand[cell] || current[cell]) continue
                if (level.getBlockState(cellPos(cell)).`is`(Blocks.SANDSTONE)) board.dug(cell) else board.destroyed(cell)
                boardDirty = true
            }
        }
        sand = current
        if (++ticks % SCAN_TICKS == 0) readRevealed(level, player)
        if (!boardDirty) return
        boardDirty = false
        recommendation = board.recommend()
    }

    private fun readRevealed(level: ClientLevel, player: LocalPlayer) {
        val area = AABB(
            FruitDiggingBoard.START_X.toDouble(), FruitDiggingBoard.GRID_Y - 1.0, FruitDiggingBoard.START_Z.toDouble(),
            FruitDiggingBoard.START_X + FruitDiggingBoard.SIZE.toDouble(), FruitDiggingBoard.GRID_Y + 4.0,
            FruitDiggingBoard.START_Z + FruitDiggingBoard.SIZE.toDouble(),
        )
        for (stand in level.getEntitiesOfClass(ArmorStand::class.java, area) { it.hasCustomName() }) {
            val fruit = FruitDiggingBoard.revealedFruit(stand.customName?.string.orEmpty()) ?: continue
            val cell = FruitDiggingBoard.cellAt(stand.blockX, stand.blockZ) ?: continue
            if (board.cells[cell].content == fruit || !player.hasLineOfSight(stand)) continue
            board.reveal(cell, fruit)
            boardDirty = true
        }
    }

    private fun cellPos(cell: Int) = BlockPos(
        FruitDiggingBoard.START_X + cell % FruitDiggingBoard.SIZE,
        FruitDiggingBoard.GRID_Y,
        FruitDiggingBoard.START_Z + cell / FruitDiggingBoard.SIZE,
    )

    private fun render(event: WorldRenderEvent) {
        when (game) {
            CarnivalLogic.Game.ZOMBIE_SHOOTOUT -> renderZombies(event)
            CarnivalLogic.Game.FRUIT_DIGGING -> if (fruitSolver.value) renderBoard(event)
            null -> Unit
        }
    }

    private fun renderZombies(event: WorldRenderEvent) {
        val shown = targets
        if (shown.isEmpty()) return
        val now = nowMs()
        WorldRenderUtil.drawGizmos(event.context) {
            for (target in shown) {
                if (!target.zombie.isAlive) continue
                val color = ARGB.opaque(target.type.color)
                val box = target.zombie.interpolatedBox(event.tickDelta, inflate = 0.05)
                if (shootoutHighlight.value) WorldRenderUtil.emitBox(this, box, color, ColorUtil.withAlpha(color, 0x30))
                if (shootoutTimers.value) {
                    val left = (target.type.lifetimeMs - (now - target.seenAt)).coerceAtLeast(0)
                    val text = String.format(Locale.ROOT, "%.1fs", left / 1000.0)
                    addText(box.center.add(0.0, box.ysize / 2 + 0.4, 0.0), text,
                        TextGizmo.Style.forColorAndCentered(color).withScale(0.6f))
                }
            }
        }
    }

    private fun renderBoard(event: WorldRenderEvent) {
        val best = recommendation
        WorldRenderUtil.drawGizmos(event.context) {
            for ((index, cell) in board.cells.withIndex()) {
                val pos = cellPos(index)
                val label = cell.bombsNearby?.toString() ?: cell.content?.label?.lowercase()?.takeIf { !cell.diggable } ?: continue
                addText(Vec3(pos.x + 0.5, pos.y + 1.3, pos.z + 0.5), label,
                    TextGizmo.Style.forColorAndCentered(LABEL_COLOR).withScale(0.4f))
            }
            if (best != null) {
                val pos = cellPos(best.cell)
                WorldRenderUtil.emitBlockBox(this, pos.x, pos.y, pos.z, BEST_COLOR, ColorUtil.withAlpha(BEST_COLOR, 0x40))
            }
        }
    }

    private fun fruitLines(): List<HudLine> {
        if (game != CarnivalLogic.Game.FRUIT_DIGGING || !fruitSolver.value) return emptyList()
        return buildList {
            recommendation?.let { add(digLine(it)) }
            val left = board.remaining().filterKeys { it.edible }.entries.sortedByDescending { it.key.points }
            if (left.isNotEmpty()) add(leftLine(left.map { it.key to it.value }))
        }
    }

    private fun fruitPreviewLines(): List<HudLine> = listOf(
        digLine(FruitDiggingBoard.Recommendation(PREVIEW_DIG_CELL, 0.12)),
        leftLine(listOf(Fruit.MANGO to 10, Fruit.APPLE to 8)),
    )

    private fun digLine(recommendation: FruitDiggingBoard.Recommendation): HudLine {
        val chance = recommendation.bombChance
        val color = when {
            chance <= 0.0 -> HudText.GOOD
            chance < RISKY_BOMB_CHANCE -> HudText.WARN
            else -> HudText.BAD
        }
        return HudLine(HudText.line("dig", FruitDiggingBoard.label(recommendation.cell), HudText.AQUA).spans +
            HudSpan(", ${(chance * 100).toInt()}% bomb", color))
    }

    private fun leftLine(left: List<Pair<Fruit, Int>>): HudLine =
        HudText.line("left", left.joinToString(", ") { (fruit, count) -> "${fruit.label.lowercase()} $count" }, HudText.GOOD)

    private const val SCAN_TICKS = 4
    private const val RISKY_BOMB_CHANCE = 0.25
    private const val PREVIEW_DIG_CELL = 17
    private const val SHOOTOUT_RANGE = 50.0
    private const val LABEL_COLOR = 0xFFFFFFFF.toInt()
    private const val BEST_COLOR = 0xFF55FF55.toInt()
}
