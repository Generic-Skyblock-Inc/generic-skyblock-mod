package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.config.HudAnchor
import dev.gsm.core.config.HudBounds
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.ui.hud.HudLine
import dev.gsm.ui.hud.HudManager
import dev.gsm.ui.hud.HudText
import dev.gsm.util.SwapGrace
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult

@GsmFeature
internal object FlowstateHelper : Feature(
    "flowstate_helper", "Flowstate", "flowstate streak and speed bonus", Category.MINING, glaciteIslands,
) {
    private const val MINING_SPEED_COLOR = 0xFFFFAA00.toInt()

    private val hud = hud("flowstate_hud", "Flowstate", HudBounds(x = 0f, y = 76f, anchor = HudAnchor.TOP_CENTER), listOf(
        "streak: 123/200",
        "speed: +369",
        "time left: 7s",
    ))

    private val detector = FlowstateLogic.MinedBlockDetector<BlockPos, BlockState>()
    private val streak = FlowstateLogic.Streak()
    private var heldStack: ItemStack = ItemStack.EMPTY
    private var level: Int? = null
    private val recentLevel = SwapGrace<Int>()

    init {
        listen<ClientTickEvent>(GsmMod.events) { onTick(it.client) }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
        HudManager.registerLineHud(this, hud, "Flowstate", preview = ::previewLines, lines = ::hudLines)
    }

    override fun onDisable() = clear()

    private fun onTick(client: Minecraft) {
        val now = nowMs()
        streak.expire(now)
        val player = client.player ?: return
        val world = client.level ?: return
        val stack = player.mainHandItem
        if (stack !== heldStack) {
            heldStack = stack
            level = FlowstateLogic.level(stack.get(DataComponents.CUSTOM_DATA)?.copyTag())
        }
        recentLevel.update(level, now)
        if (level == null) {
            detector.clear()
            return
        }
        val hit = client.hitResult as? BlockHitResult
        val target = hit?.takeIf { client.options.keyAttack.isDown && it.type == HitResult.Type.BLOCK }?.blockPos
            ?.takeIf { breakable(world.getBlockState(it)) }
        if (detector.tick(target, world::getBlockState)) streak.mined(now)
    }

    private fun breakable(state: BlockState): Boolean = !state.isAir && !state.`is`(Blocks.BEDROCK)

    private fun hudLines(): List<HudLine> {
        val bonusLevel = recentLevel.value(nowMs()) ?: return emptyList()
        if (streak.blocks == 0) return emptyList()
        return lines(streak.blocks, streak.speedBonus(bonusLevel), (streak.remainingMs(nowMs()) + 999) / 1000)
    }

    private fun previewLines(): List<HudLine> = lines(123, 369, 7)

    private fun lines(blocks: Int, speedBonus: Int, secondsLeft: Long): List<HudLine> {
        val count = if (blocks < FlowstateLogic.MAX_STREAK) "$blocks/${FlowstateLogic.MAX_STREAK}" else "$blocks"
        return listOf(
            HudText.line("streak", count, HudText.progressColor(blocks, FlowstateLogic.MAX_STREAK)),
            HudText.line("speed", "+$speedBonus", MINING_SPEED_COLOR),
            HudText.line("time left", "${secondsLeft}s", HudText.AQUA),
        )
    }

    private fun clear() {
        detector.clear()
        streak.clear()
        heldStack = ItemStack.EMPTY
        level = null
        recentLevel.clear()
    }
}
