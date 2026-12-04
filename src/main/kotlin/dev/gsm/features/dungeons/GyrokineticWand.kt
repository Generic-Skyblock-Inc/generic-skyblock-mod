package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.Direction
import net.minecraft.util.ARGB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object GyrokineticWand : Feature(
    "gyrokinetic_wand", "Gyrokinetic Wand", "cooldown and radius preview", Category.DUNGEONS, islands = emptySet(), defaultEnabled = true,
) {
    private val cooldownTimer = toggle("gyro_timer", "Cooldown", true)
    private val radiusPreview = toggle("gyro_preview", "Radius Preview", true)
    private val readyColor = color("gyro_ready_color", "Ready Color", 0x55FF55)
    private val cooldownColor = color("gyro_cooldown_color", "Cooldown Color", 0xFFAA33)

    private const val ITEM_ID = "GYROKINETIC_WAND"
    private const val CAST_WINDOW_TICKS = 30
    private const val RING_SEGMENTS = 64
    private const val RADIUS = 10.0

    private val tracker = DungeonUtilityLogic.GyroTracker()
    private var tick = 0L
    private var useTick: Long? = null
    private var ringCenter: Vec3? = null

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<ChatMessageEvent>(GsmMod.events, handler = ::onChat)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        DungeonItemUse.onMainHandUse(::active) { player ->
            if (DungeonItemUse.heldId(player) == ITEM_ID && tracksCasts()) useTick = tick
        }
    }

    fun hudCooldownTicks(): Long? = if (enabled && cooldownTimer.value) tracker.remaining(tick).takeIf { it > 0 } else null

    override fun onDisable() = clear()

    private fun active() = enabled && GsmMod.skyBlock.inSkyBlock

    private fun tracksCasts() = cooldownTimer.value || radiusPreview.value

    private fun onTick(event: ClientTickEvent) {
        val player = event.client.player
        val level = event.client.level
        if (!active() || player == null || level == null) {
            clear()
            return
        }
        tick++
        ringCenter = if (radiusPreview.value && DungeonItemUse.heldId(player) == ITEM_ID) findRingCenter(player, level) else null
    }

    private fun onChat(event: ChatMessageEvent) {
        if (!active() || !event.actionbar || !tracksCasts() || !DungeonUtilityLogic.isGravityStormCast(event.plain.trim())) return
        val used = useTick ?: return
        if (tick - used > CAST_WINDOW_TICKS) return
        val player = Minecraft.getInstance().player ?: return
        val mage = if (GsmMod.skyBlock.island == SkyBlockIsland.CATACOMBS) {
            DungeonUtilityLogic.mageInParty(player.gameProfile.name, GsmMod.skyBlock.tabLines)
        } else {
            null
        }
        tracker.confirmCast(tick, mage)
        useTick = null
    }

    private fun findRingCenter(player: LocalPlayer, level: ClientLevel): Vec3? {
        val hit = player.pick(25.0, 1f, false) as? BlockHitResult ?: return null
        if (hit.type != HitResult.Type.BLOCK) return null
        val pos = hit.blockPos
        val state = level.getBlockState(pos)
        val surface = state.getCollisionShape(level, pos)
        val above = pos.above()
        if (surface.isEmpty || !level.getBlockState(above).getCollisionShape(level, above).isEmpty) return null
        return Vec3(pos.x + 0.5, pos.y + surface.max(Direction.Axis.Y) + 0.025, pos.z + 0.5)
    }

    private fun render(event: WorldRenderEvent) {
        if (!active()) return
        val center = ringCenter?.takeIf { radiusPreview.value } ?: return
        WorldRenderUtil.drawGizmos(event.context) {
            val color = ARGB.opaque(if (tracker.remaining(tick) > 0) cooldownColor.value else readyColor.value)
            WorldRenderUtil.emitCircle(this, center.x, center.y, center.z, RADIUS, RING_SEGMENTS, color)
        }
    }

    private fun clear() {
        tick = 0
        useTick = null
        tracker.clear()
        ringCenter = null
    }
}
