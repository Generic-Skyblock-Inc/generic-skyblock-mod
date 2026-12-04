package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.core.BlockPos
import net.minecraft.util.ARGB
import net.minecraft.world.item.FishingRodItem
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.AABB

@GsmFeature
internal object SulphurSkitter : Feature(
    "sulphur_skitter", "Sulphur Skitter", "shows the fishing area around the nearest sponge", Category.FISHING,
    islands = setOf(SkyBlockIsland.CRIMSON_ISLE),
) {
    private const val SPONGE_SCAN_INTERVAL = 100
    private const val SPONGE_RANGE = 15
    private const val SKITTER_RADIUS = 4.0
    private const val RENDER_RANGE = 50.0

    private val boxColor = color("skitter_color", "Skitter Box Color", 0xFFFFAA00.toInt())

    private var scanDelay = 0

    @Volatile
    private var box: AABB? = null

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderBox)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        scanDelay = 0
        box = null
    }

    private fun onTick(event: ClientTickEvent) {
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        if (scanDelay-- > 0) return
        scanDelay = SPONGE_SCAN_INTERVAL - 1
        if (player.mainHandItem.item !is FishingRodItem) {
            box = null
            return
        }
        val feet = player.blockPosition()
        val sponge = BlockPos.betweenClosed(feet.offset(-SPONGE_RANGE, -SPONGE_RANGE, -SPONGE_RANGE), feet.offset(SPONGE_RANGE, SPONGE_RANGE, SPONGE_RANGE))
            .filter { level.getBlockState(it).`is`(Blocks.SPONGE) }
            .minByOrNull { it.distSqr(feet) }
        box = sponge?.let {
            AABB(it.x - SKITTER_RADIUS, it.y - SKITTER_RADIUS, it.z - SKITTER_RADIUS,
                it.x + SKITTER_RADIUS + 1.0, it.y + SKITTER_RADIUS + 1.0, it.z + SKITTER_RADIUS + 1.0)
        }
    }

    private fun renderBox(event: WorldRenderEvent) {
        val current = box ?: return
        if (WorldRenderUtil.cameraPos(event.context).distanceToSqr(current.center) > RENDER_RANGE * RENDER_RANGE) return
        val color = ARGB.opaque(boxColor.value)
        WorldRenderUtil.drawGizmos(event.context) { WorldRenderUtil.emitBox(this, current, color, ColorUtil.withAlpha(color, 0x18)) }
    }
}
