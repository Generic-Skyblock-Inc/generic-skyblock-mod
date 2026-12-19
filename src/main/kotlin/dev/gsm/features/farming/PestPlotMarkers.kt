package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.config.Setting
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.farming.GardenPlotsLogic.PlotArea
import dev.gsm.util.ColorUtil
import dev.gsm.util.GizmoDepth
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.util.ARGB
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import kotlin.math.sqrt

internal class PestPlotMarkers(
    private val infestedBorders: () -> Boolean,
    private val infestedWaypoints: () -> Boolean,
    private val vacuumGuess: () -> Boolean,
    private val infestedColor: Setting<Int>,
) {
    private val logger = LoggerFactory.getLogger("GSM Pest Plots")
    private val particleTap = ParticlePacketTap(logger, "vacuum")
    private val guesser = GardenPlotsLogic.PestGuesser()
    private var vacuumUsedAt: Long? = null
    private var attackWasDown = false

    @Volatile
    private var guess: Vec3? = null

    fun tick(client: Minecraft) {
        val player = client.player ?: return
        val level = client.level ?: return
        if (!vacuumGuess()) {
            clear()
            return
        }
        startPacketTap(client, level)
        val attackDown = client.options.keyAttack.isDown && client.gui.screen() == null
        if (attackDown && !attackWasDown && !player.isShiftKeyDown &&
            GardenPlotsLogic.isVacuum(SkyBlockItemUtil.metadata(player.mainHandItem).id)
        ) {
            guesser.reset()
            guess = null
            vacuumUsedAt = nowMs()
        }
        attackWasDown = attackDown
        val usedAt = vacuumUsedAt ?: return
        val elapsed = nowMs() - usedAt
        val current = guess
        when {
            elapsed > GUESS_LIFETIME_MS -> resetGuess()
            current != null && elapsed > 1_000 && horizontalDistance(player.position(), current) < ARRIVED_DISTANCE -> resetGuess()
        }
    }

    fun observeChat(plain: String) {
        if (plain.trim() == NO_PESTS) resetGuess()
    }

    fun render(event: WorldRenderEvent, infestedPlots: List<String>) {
        val player = Minecraft.getInstance().player ?: return
        val infested = infestedPlots.mapNotNull(GardenPlotsLogic::area)
        val currentName = GardenPlotsLogic.plotAt(player.x, player.z)
        val base = PlotBorder.baseY(player)
        val camera = WorldRenderUtil.cameraPos(event.context)
        val pestGuess = guess
        val color = ARGB.opaque(infestedColor.value)
        WorldRenderUtil.drawGizmos(event.context) {
            if (infestedBorders()) {
                for (area in infested) PlotBorder.emit(this, area, base, color)
            }
        }
        WorldRenderUtil.drawGizmos(event.context, GizmoDepth.THROUGH_WALLS) {
            if (infestedWaypoints()) {
                for (area in infested) {
                    if (area.plot == currentName) continue
                    WorldRenderUtil.emitBeacon(this, area.centerX, base.toDouble(), area.centerZ, color, BEACON_HEIGHT, 3f)
                    WorldRenderUtil.emitDistanceText(this, camera, area.centerX, base + LABEL_HEIGHT, area.centerZ, plotLabel(area), color)
                }
            }
            if (vacuumGuess() && pestGuess != null) {
                val box = AABB(pestGuess.x - 0.5, pestGuess.y - 0.5, pestGuess.z - 0.5, pestGuess.x + 0.5, pestGuess.y + 0.5, pestGuess.z + 0.5)
                WorldRenderUtil.emitBox(this, box, ARGB.opaque(GUESS_COLOR), ColorUtil.withAlpha(GUESS_COLOR, 0x40))
                WorldRenderUtil.emitBeacon(this, pestGuess.x, pestGuess.y, pestGuess.z, ARGB.opaque(GUESS_COLOR), BEACON_HEIGHT, 2f)
                WorldRenderUtil.emitDistanceText(this, camera, pestGuess.x, pestGuess.y + 1.2, pestGuess.z, "pest guess", ARGB.opaque(GUESS_COLOR))
            }
        }
    }

    fun clear() {
        particleTap.detach()
        resetGuess()
        attackWasDown = false
    }

    private fun onParticle(position: Vec3) {
        val usedAt = vacuumUsedAt ?: return
        if (nowMs() - usedAt > TRAIL_WINDOW_MS) return
        val player = Minecraft.getInstance().player ?: return
        if (guesser.add(position, player.position())) guess = guesser.guess
    }

    private fun startPacketTap(client: Minecraft, level: ClientLevel) {
        particleTap.attach(client) { packet, isCurrent ->
            //? if >=26.3 {
            /*val still = packet.xMaxSpeed == 0f && packet.yMaxSpeed == 0f && packet.zMaxSpeed == 0f
            *///?} else {
            val still = packet.maxSpeed == 0f
            //?}
            if (packet.particle.type == ParticleTypes.ANGRY_VILLAGER && packet.count == 1 && still &&
                packet.xDist == 0f && packet.yDist == 0f && packet.zDist == 0f
            ) {
                val position = Vec3(packet.x, packet.y, packet.z)
                client.execute {
                    if (client.level === level && isCurrent() && GsmMod.skyBlock.island == SkyBlockIsland.GARDEN) onParticle(position)
                }
            }
        }
    }

    private fun plotLabel(area: PlotArea): String {
        val pests = PlotsWidget.knownPests(area.plot)
        val name = if (area.plot == PlotsWidgetLogic.BARN) "barn" else "plot ${area.plot}"
        return if (pests == null) "$name has pests" else "$name, $pests pests"
    }

    private fun horizontalDistance(a: Vec3, b: Vec3): Double {
        val dx = a.x - b.x
        val dz = a.z - b.z
        return sqrt(dx * dx + dz * dz)
    }

    private fun resetGuess() {
        guesser.reset()
        guess = null
        vacuumUsedAt = null
    }

    private companion object {
        const val NO_PESTS = "There are not any Pests on your Garden right now! Keep farming!"
        const val TRAIL_WINDOW_MS = 5_000L
        const val GUESS_LIFETIME_MS = 20_000L
        const val ARRIVED_DISTANCE = 8.0
        const val BEACON_HEIGHT = 60.0
        const val LABEL_HEIGHT = 12.0
        const val GUESS_COLOR = 0xFFFF55
    }
}
