package dev.gsm.features.general.navigation

import dev.gsm.core.event.WorldRenderEvent
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.phys.Vec3

internal class WalkLead(
    private val probe: WalkProbe,
    player: LocalPlayer,
    stops: List<GraphVec>,
    breaks: BooleanArray = BooleanArray(0),
    everyStop: Boolean = false,
    previous: WalkLead? = null,
) {
    private val guide: WalkGuide = WalkGuide(
        probe, movementProfile(player), WalkGuide.headBlock(player.position().toGraphVec()), stops, breaks, previous?.guide?.trail, everyStop,
    )
    private val renderer = PathRenderer(guide.trail, stops.last())

    val strayed: Double get() = guide.trail.strayed
    val remaining: Double get() = guide.trail.remaining
    val rejoined: Boolean get() = guide.rejoined

    fun update(player: LocalPlayer, nextStop: Int = 0) =
        guide.update(player.position().toGraphVec(), player.hasFooting, nextStop)

    fun restart(player: LocalPlayer, nextStop: Int) = guide.restart(player.position().toGraphVec(), nextStop)

    fun render(event: WorldRenderEvent, color: Int, lineWidth: Float, reach: Double = PathRenderer.MAX_DISTANCE) {
        val player = Minecraft.getInstance().player ?: return
        val feet = player.getPosition(event.tickDelta).toGraphVec()
        val eye = player.getEyePosition(event.tickDelta).toGraphVec()
        renderer.follow(feet, eye, eye, startFromEye = false, probe, System.nanoTime())
        renderer.renderLine(event.context, eye, color, lineWidth, reach)
    }
}

internal fun Vec3.toGraphVec() = GraphVec(x, y, z)

internal val LocalPlayer.hasFooting: Boolean get() = onGround() || isInWater || onClimbable()

internal fun movementProfile(player: LocalPlayer): MovementProfile =
    MovementProfile.fromJumpBoost(player.getAttributeValue(Attributes.JUMP_STRENGTH), player.getEffect(MobEffects.JUMP_BOOST)?.amplifier)
