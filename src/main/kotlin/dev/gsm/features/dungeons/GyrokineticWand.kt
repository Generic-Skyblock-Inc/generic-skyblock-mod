package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.Direction
import net.minecraft.util.ARGB
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object GyrokineticWand : Feature(
    "gyrokinetic_wand", "Gyrokinetic Wand", "radius preview", Category.DUNGEONS, islands = emptySet(), defaultEnabled = true,
) {
    private val radiusPreview = toggle("gyro_preview", "Radius Preview", true)
    private val readyColor = color("gyro_ready_color", "Ready Color", 0x55FF55, visibleWhen = { radiusPreview.value })
    private val cooldownColor = color("gyro_cooldown_color", "Cooldown Color", 0xFFAA33, visibleWhen = { radiusPreview.value })

    private const val RING_SEGMENTS = 64
    private const val RADIUS = 10.0

    private var ringCenter: Vec3? = null

    init {
        GyroCooldown.trackWhile(::previewing)
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { ringCenter = null }
    }

    override fun onDisable() {
        ringCenter = null
    }

    private fun previewing() = enabled && radiusPreview.value && GsmMod.skyBlock.inSkyBlock

    private fun onTick(event: ClientTickEvent) {
        val player = event.client.player
        val level = event.client.level
        ringCenter = if (previewing() && player != null && level != null && GyroCooldown.holding(player)) {
            findRingCenter(player, level)
        } else {
            null
        }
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
        val center = ringCenter?.takeIf { previewing() } ?: return
        WorldRenderUtil.drawGizmos(event.context) {
            val color = ARGB.opaque(if (GyroCooldown.remainingTicks() != null) cooldownColor.value else readyColor.value)
            WorldRenderUtil.emitCircle(this, center.x, center.y, center.z, RADIUS, RING_SEGMENTS, color)
        }
    }
}
