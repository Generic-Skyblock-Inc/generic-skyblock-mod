package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ParticleSpawnCheck
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory

@GsmFeature
internal object Geyser : Feature(
    "geyser", "Geyser", "geyser box and cloud hiding", Category.FISHING,
    setOf(SkyBlockIsland.CRIMSON_ISLE), defaultEnabled = true,
) {
    private val showBox = toggle("geyser_box", "Geyser Box", true)
    private val onlyFishing = toggle("geyser_only_fishing", "Only While Fishing") { showBox.value }
    private val boxColor = color("geyser_color", "Geyser Color", 0x60FF5500, { showBox.value })
    private val hideClouds = toggle("hide_geyser_particles", "Hide Geyser Clouds").describedAs("while your bobber is in the geyser")

    private val logger = LoggerFactory.getLogger("GSM Geyser")
    private val particleTap = ParticlePacketTap(logger, "geyser")
    private var center: Vec3? = null

    init {
        GsmMod.events.subscribe<ClientTickEvent>(enabledCheck = { enabled }) { tick(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<ParticleSpawnCheck>(GsmMod.events, handler = ::hideCloud)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun onCrimsonIsle() = GsmMod.skyBlock.island == SkyBlockIsland.CRIMSON_ISLE

    private fun tick(client: Minecraft) {
        val level = client.level ?: return
        if (client.player == null) return
        if ((showBox.value || hideClouds.value) && onCrimsonIsle()) startParticleTap(client, level) else particleTap.detach()
    }

    private fun render(event: WorldRenderEvent) {
        val camera = WorldRenderUtil.cameraPos(event.context)
        val geyser = center?.takeIf { showBox.value && onCrimsonIsle() && shown(it, camera) } ?: return
        WorldRenderUtil.drawGizmos(event.context) {
            val color = boxColor.value
            val half = FishingHelpersLogic.GEYSER_HALF_WIDTH
            val surface = FishingHelpersLogic.GEYSER_SURFACE_Y
            val box = AABB(geyser.x - half, surface - 0.1, geyser.z - half, geyser.x + half, surface - 0.09, geyser.z + half)
            WorldRenderUtil.emitBox(this, box, color or OPAQUE, color)
        }
    }

    private fun shown(geyser: Vec3, camera: Vec3): Boolean {
        val dx = geyser.x - camera.x
        val dz = geyser.z - camera.z
        if (dx * dx + dz * dz > FishingHelpersLogic.GEYSER_RENDER_RANGE * FishingHelpersLogic.GEYSER_RENDER_RANGE) return false
        return !onlyFishing.value || Minecraft.getInstance().player?.fishing != null
    }

    private fun hideCloud(check: ParticleSpawnCheck) {
        if (!hideClouds.value || check.particle.type != ParticleTypes.CLOUD) return
        if (!onCrimsonIsle() || GsmMod.skyBlock.area != FishingHelpersLogic.GEYSER_AREA) return
        val geyser = center ?: return
        val bobber = Minecraft.getInstance().player?.fishing?.position() ?: return
        if (FishingHelpersLogic.hidesGeyserParticle(geyser, bobber, Vec3(check.x, check.y, check.z))) check.cancel()
    }

    private fun startParticleTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            //? if >=26.3 {
            /*val speed = packet.xMaxSpeed
            *///?} else {
            val speed = packet.maxSpeed
            //?}
            if (packet.particle.type == ParticleTypes.CLOUD &&
                FishingHelpersLogic.isGeyserParticle(packet.count, speed, packet.xDist, packet.yDist, packet.zDist)
            ) {
                val position = Vec3(packet.x, packet.y, packet.z)
                client.execute {
                    if (client.level === level && isCurrent() && GsmMod.skyBlock.area == FishingHelpersLogic.GEYSER_AREA) center = position
                }
            }
        }
    }

    private fun clear() {
        particleTap.detach()
        center = null
    }

    private const val OPAQUE = 0xFF000000.toInt()
}
