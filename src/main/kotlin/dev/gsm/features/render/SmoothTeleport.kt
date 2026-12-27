package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.general.ClientTweaks
import dev.gsm.util.cleanText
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
import kotlin.math.max

internal object SmoothTeleport {
    private val logger = LoggerFactory.getLogger(SmoothTeleport::class.java)
    private val camera = TeleportCamera()
    private var eyeBefore: Vec3? = null
    private var reportedFailure = false

    fun onUse(player: Player, level: Level, hand: InteractionHand): InteractionResult {
        guarded {
            if (level !is ClientLevel || player !is LocalPlayer || hand != InteractionHand.MAIN_HAND) return@guarded
            if (!ClientTweaks.smoothTeleports() || !GsmMod.skyBlock.inSkyBlock) return@guarded
            val ability = TeleportItems.ability(player.mainHandItem, player.isShiftKeyDown) ?: return@guarded
            val now = nowMs()
            camera.update(player.eyePosition, now, ClientTweaks.glideTimeMs())
            val ping = GsmMod.ping.lastPingMs
            val forgetAt = now + (ping ?: 0) + USE_WINDOW_MS
            val landing = if (ping == null) null else predictedEye(player, level, ability)
            if (ping == null || landing == null) {
                camera.cast(forgetAt)
            } else {
                val giveUpAt = now + ping + SERVER_TICK_MS + ClientTweaks.maxExtraLagMs()
                camera.predict(player.eyePosition, landing, now, giveUpAt, max(giveUpAt, forgetAt), ClientTweaks.glideTimeMs())
            }
        }
        return InteractionResult.PASS
    }

    private fun predictedEye(player: LocalPlayer, level: ClientLevel, ability: TeleportAbility): Vec3? {
        if (!ClientTweaks.predicts(ability.kind) || !camera.canPredict || !canAfford(player, ability.kind)) return null
        val eyeHeight = player.eyeHeight.toDouble()
        val feet = predictedFeet(player) ?: player.position()
        val aimHeight = TeleportOverlay.aimEyeHeight(player.isCrouching)
        val landing = TeleportLogic.landingFeet(
            ability, feet.add(0.0, aimHeight, 0.0), aimHeight, player.getViewVector(1f), TeleportItems.blocks(level),
        )?.add(0.0, eyeHeight, 0.0) ?: return null
        val start = feet.add(0.0, eyeHeight, 0.0)
        return landing.takeIf { start.distanceTo(it) >= MIN_DISTANCE && !blocked(level, player, start, it) }
    }

    fun predictedFeet(player: LocalPlayer): Vec3? = camera.landing?.subtract(0.0, player.eyeHeight.toDouble(), 0.0)

    private fun canAfford(player: LocalPlayer, kind: TeleportKind): Boolean {
        val mana = GsmMod.skyBlock.mana ?: return true
        val lore = SkyBlockItemUtil.metadata(player.mainHandItem).lore.map(::cleanText)
        val cost = TeleportLogic.manaCost(lore, kind) ?: return true
        return mana + (GsmMod.skyBlock.overflowMana ?: 0) >= cost
    }

    @JvmStatic
    fun beforeServerTeleport() = guarded {
        val client = Minecraft.getInstance()
        if (client.isSameThread) eyeBefore = client.player?.eyePosition
    }

    @JvmStatic
    fun afterServerTeleport() = guarded {
        val client = Minecraft.getInstance()
        if (!client.isSameThread) return@guarded
        val before = eyeBefore ?: return@guarded
        eyeBefore = null
        if (camera.idle) return@guarded
        val player = client.player ?: return@guarded
        val level = client.level ?: return@guarded
        val after = player.eyePosition
        if (before.distanceTo(after) < MIN_DISTANCE) return@guarded
        val now = nowMs()
        camera.teleported(before, after, now, ClientTweaks.glideTimeMs()) { from, to -> !blocked(level, player, from, to) }
    }

    private fun blocked(level: ClientLevel, player: LocalPlayer, from: Vec3, to: Vec3): Boolean =
        level.clip(ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).type != HitResult.Type.MISS

    @JvmStatic
    fun cameraPosition(position: Vec3): Vec3 {
        if (camera.idle) return position
        if (!ClientTweaks.smoothTeleports()) {
            reset()
            return position
        }
        return try {
            val now = nowMs()
            camera.update(position, now, ClientTweaks.glideTimeMs())
            camera.shown(position, now)
        } catch (failure: Exception) {
            report(failure)
            reset()
            position
        }
    }

    fun reset() {
        eyeBefore = null
        camera.reset()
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

    private const val MIN_DISTANCE = 0.5
    private const val SERVER_TICK_MS = 50L
    private const val USE_WINDOW_MS = 500L
}
