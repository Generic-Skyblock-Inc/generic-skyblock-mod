package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.features.general.ClientTweaks
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.entity.player.Player
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory

internal object SmoothTeleport {
    private val logger = LoggerFactory.getLogger(SmoothTeleport::class.java)
    private val glide = CameraGlide()
    private val recentUse = TeleportUseWindow(USE_WINDOW_MS)
    private var pending: Vec3? = null
    private var reportedFailure = false

    fun onUse(player: Player, level: Level, hand: InteractionHand): InteractionResult {
        guarded {
            if (level !is ClientLevel || player !is LocalPlayer || hand != InteractionHand.MAIN_HAND) return@guarded
            if (!ClientTweaks.smoothTeleports() || !GsmMod.skyBlock.inSkyBlock) return@guarded
            if (TeleportItems.ability(player.mainHandItem, player.isShiftKeyDown) == null) return@guarded
            recentUse.use(nowMs())
        }
        return InteractionResult.PASS
    }

    @JvmStatic
    fun beforeServerTeleport() = guarded {
        val client = Minecraft.getInstance()
        if (!client.isSameThread) return@guarded
        pending = null
        val now = nowMs()
        if (!recentUse.consume(now) || !ClientTweaks.smoothTeleports() || !GsmMod.skyBlock.inSkyBlock) return@guarded
        val player = client.player ?: return@guarded
        val remaining = glide.remaining(now)
        val eye = player.eyePosition
        pending = Vec3(eye.x + glide.offsetX(remaining), eye.y + glide.offsetY(remaining), eye.z + glide.offsetZ(remaining))
    }

    @JvmStatic
    fun afterServerTeleport() = guarded {
        val client = Minecraft.getInstance()
        if (!client.isSameThread || !ClientTweaks.smoothTeleports()) return@guarded
        val before = pending ?: return@guarded
        pending = null
        val player = client.player ?: return@guarded
        val level = client.level ?: return@guarded
        val after = player.eyePosition
        if (blocked(level, player, before, after)) return@guarded
        glide.start(before.x - after.x, before.y - after.y, before.z - after.z, nowMs(), ClientTweaks.glideTimeMs(), MAX_DISTANCE)
    }

    private fun blocked(level: ClientLevel, player: LocalPlayer, from: Vec3, to: Vec3): Boolean =
        level.clip(ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).type != HitResult.Type.MISS

    @JvmStatic
    fun cameraOffset(position: Vec3): Vec3 {
        if (!ClientTweaks.smoothTeleports() || !glide.active) return position
        return try {
            val remaining = glide.remaining(nowMs())
            if (remaining <= 0.0) position
            else position.add(glide.offsetX(remaining), glide.offsetY(remaining), glide.offsetZ(remaining))
        } catch (failure: Exception) {
            report(failure)
            glide.stop()
            position
        }
    }

    fun reset() {
        pending = null
        recentUse.clear()
        glide.stop()
    }

    private inline fun guarded(action: () -> Unit) {
        try {
            action()
        } catch (failure: Exception) {
            report(failure)
            reset()
        }
    }

    private fun report(failure: Exception) {
        val message = "Smooth teleport failed"
        if (reportedFailure) {
            logger.debug(message, failure)
        } else {
            reportedFailure = true
            logger.warn(message, failure)
        }
    }

    private const val MAX_DISTANCE = 64.0
    private const val USE_WINDOW_MS = 500L
}
