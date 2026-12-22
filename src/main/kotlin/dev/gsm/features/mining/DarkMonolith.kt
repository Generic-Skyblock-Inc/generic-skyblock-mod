package dev.gsm.features.mining

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.foraging.BlockHighlightScanner
import dev.gsm.util.ClientFeedback
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object DarkMonolith : Feature(
    "dark_monolith", "Dark Monolith", "highlights and alerts for dark monoliths", Category.MINING,
    setOf(SkyBlockIsland.DWARVEN_MINES), defaultEnabled = true,
) {
    private val highlight = toggle("dark_monolith", "Highlight Dark Monolith", true)
    private val title = toggle("dark_monolith_title", "Dark Monolith Title", true)

    private val monolithScanner = BlockHighlightScanner<Unit>(radiusChunks = 3, chunksPerTick = 2)
    private var titledMonolith: BlockPos? = null
    private var ticks = 0

    @Volatile
    private var visibleMonolith: BlockPos? = null

    init {
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && MiningSuiteLogic.isMonolithLooted(event.plain)) visibleMonolith = null
        }
        listen<ClientTickEvent>(GsmMod.events) { tickMonolith(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderMonolith)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun tickMonolith(client: Minecraft) {
        val level = client.level ?: return
        val player = client.player ?: return
        if (!highlight.value && !title.value) {
            clearScan()
            return
        }
        monolithScanner.tick(level, player.chunkPosition(), { it.`is`(Blocks.DRAGON_EGG) }) { _, _, _ -> Unit }
        if (++ticks % MONOLITH_CHECK_INTERVAL != 0) return
        val visible = monolithScanner.highlights.keys.firstOrNull { canSee(player, it) }
        visibleMonolith = visible
        if (visible != null && visible != titledMonolith && title.value) {
            ClientFeedback.sendTitle("Dark monolith", "", ChatFormatting.LIGHT_PURPLE)
            ClientFeedback.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP)
        }
        if (visible != null) titledMonolith = visible
    }

    private fun canSee(player: LocalPlayer, block: BlockPos): Boolean {
        val eye = player.eyePosition
        val center = Vec3.atCenterOf(block)
        if (eye.distanceToSqr(center) > MONOLITH_RANGE * MONOLITH_RANGE) return false
        val hit = player.level().clip(ClipContext(eye, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
        return hit.type == HitResult.Type.MISS || hit.blockPos == block
    }

    private fun renderMonolith(event: WorldRenderEvent) {
        if (!highlight.value) return
        val egg = visibleMonolith ?: return
        val level = Minecraft.getInstance().level ?: return
        if (!level.getBlockState(egg).`is`(Blocks.DRAGON_EGG)) return
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBlockBox(this, egg.x, egg.y, egg.z, MONOLITH_COLOR, ColorUtil.withAlpha(MONOLITH_COLOR, 0x40))
        }
    }

    private fun clearScan() {
        if (visibleMonolith == null && monolithScanner.highlights.isEmpty()) return
        monolithScanner.clear()
        visibleMonolith = null
    }

    private fun clear() {
        monolithScanner.clear()
        visibleMonolith = null
        titledMonolith = null
        ticks = 0
    }

    private const val MONOLITH_CHECK_INTERVAL = 10
    private const val MONOLITH_RANGE = 48.0
    private const val MONOLITH_COLOR = 0xFFAA00AA.toInt()
}
