package dev.gsm.features.fishing

import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.util.ARGB
import net.minecraft.world.item.FishingRodItem
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB

internal object SulphurSkitter {
    private const val SPONGE_SCAN_INTERVAL = 100
    private const val SPONGE_RANGE = 15
    private const val SKITTER_RADIUS = 4.0
    private const val RENDER_RANGE = 50.0

    private var scanDelay = 0

    @Volatile
    private var box: AABB? = null

    fun clear() {
        scanDelay = 0
        box = null
    }

    fun tick(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (scanDelay-- > 0) return
        scanDelay = SPONGE_SCAN_INTERVAL - 1
        if (player.mainHandItem.item !is FishingRodItem) {
            box = null
            return
        }
        val feet = player.blockPosition()
        val sponge = BlockPos.betweenClosed(feet.offset(-SPONGE_RANGE, -SPONGE_RANGE, -SPONGE_RANGE), feet.offset(SPONGE_RANGE, SPONGE_RANGE, SPONGE_RANGE))
            .asSequence()
            .filter { level.getBlockState(it).`is`(Blocks.SPONGE) }
            .map(BlockPos::immutable)
            .minByOrNull { it.distSqr(feet) }
        box = sponge?.let {
            AABB(it.x - SKITTER_RADIUS, it.y - SKITTER_RADIUS, it.z - SKITTER_RADIUS,
                it.x + SKITTER_RADIUS + 1.0, it.y + SKITTER_RADIUS + 1.0, it.z + SKITTER_RADIUS + 1.0)
        }
    }

    fun render(event: WorldRenderEvent, boxColor: Int) {
        val current = box ?: return
        if (WorldRenderUtil.cameraPos(event.context).distanceToSqr(current.center) > RENDER_RANGE * RENDER_RANGE) return
        val color = ARGB.opaque(boxColor)
        WorldRenderUtil.drawGizmos(event.context) { WorldRenderUtil.emitBox(this, current, color, ColorUtil.withAlpha(color, 0x18)) }
    }
}
