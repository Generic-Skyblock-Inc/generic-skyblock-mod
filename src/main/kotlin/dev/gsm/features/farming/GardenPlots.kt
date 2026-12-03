package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.event.ChatMessageEvent
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticlePacketTap
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.features.farming.GardenPlotsLogic.PlotArea
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.util.ARGB
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import org.slf4j.LoggerFactory
import kotlin.math.floor
import kotlin.math.sqrt

@GsmFeature
internal object GardenPlots : Feature(
    "garden_plots", "Plot Borders", "plot borders and pest waypoints",
    Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val currentBorder = toggle("current_border", "Current Plot Border", true)
    private val infestedBorders = toggle("infested_borders", "Infested Plot Borders", true)
    private val pestFinder = toggle("pest_finder", "Infested Plot Waypoints", true)
    private val vacuumGuess = toggle("vacuum_guess", "Vacuum Trail Waypoint", true)
    private val borderColor = color("border_color", "Border Color", 0x55FFFF)
    private val infestedColor = color("infested_color", "Infested Color", 0xFF5555)

    private val logger = LoggerFactory.getLogger("GSM Garden Plots")
    private val particleTap = ParticlePacketTap(logger, "vacuum")
    private val guesser = GardenPlotsLogic.PestGuesser()
    private var vacuumUsedAt: Long? = null
    private var attackWasDown = false

    @Volatile
    private var guess: Vec3? = null

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<ChatMessageEvent>(GsmMod.events) { event ->
            if (!event.actionbar && event.plain.trim() == NO_PESTS) resetGuess()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun tick(client: Minecraft) {
        val player = client.player ?: return
        val level = client.level ?: return
        if (!vacuumGuess.value) {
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

    private fun render(event: WorldRenderEvent) {
        val player = Minecraft.getInstance().player ?: return
        val infested = infestedPlots().mapNotNull(GardenPlotsLogic::area)
        val currentName = GardenPlotsLogic.plotAt(player.x, player.z)
        val current = currentName?.let(GardenPlotsLogic::area)
        val base = floor(player.y).toInt() - BORDER_BELOW
        val camera = WorldRenderUtil.cameraPos(event.context)
        val pestGuess = guess
        WorldRenderUtil.drawGizmos(event.context) {
            if (currentBorder.value && current != null && (!infestedBorders.value || infested.none { it.plot == current.plot })) {
                border(this, current, base, ARGB.opaque(borderColor.value))
            }
            if (infestedBorders.value) {
                for (area in infested) border(this, area, base, ARGB.opaque(infestedColor.value))
            }
            if (pestFinder.value) {
                for (area in infested) {
                    if (area.plot == currentName) continue
                    val color = ARGB.opaque(infestedColor.value)
                    WorldRenderUtil.emitBeacon(this, area.centerX, base.toDouble(), area.centerZ, color, BEACON_HEIGHT, 3f)
                    WorldRenderUtil.emitDistanceText(this, camera, area.centerX, base + LABEL_HEIGHT, area.centerZ, plotLabel(area), color)
                }
            }
            if (vacuumGuess.value && pestGuess != null) {
                val box = AABB(pestGuess.x - 0.5, pestGuess.y - 0.5, pestGuess.z - 0.5, pestGuess.x + 0.5, pestGuess.y + 0.5, pestGuess.z + 0.5)
                WorldRenderUtil.emitBox(this, box, ARGB.opaque(GUESS_COLOR), ColorUtil.withAlpha(GUESS_COLOR, 0x40))
                WorldRenderUtil.emitBeacon(this, pestGuess.x, pestGuess.y, pestGuess.z, ARGB.opaque(GUESS_COLOR), BEACON_HEIGHT, 2f)
                WorldRenderUtil.emitDistanceText(this, camera, pestGuess.x, pestGuess.y + 1.2, pestGuess.z, "pest guess", ARGB.opaque(GUESS_COLOR))
            }
        }
    }

    private fun border(primitives: GizmoPrimitives, area: PlotArea, base: Int, color: Int) {
        val bottom = base.toDouble()
        val top = (base + BORDER_HEIGHT).toDouble()
        val corners = listOf(
            area.minX.toDouble() to area.minZ.toDouble(), area.maxX.toDouble() to area.minZ.toDouble(),
            area.maxX.toDouble() to area.maxZ.toDouble(), area.minX.toDouble() to area.maxZ.toDouble(),
        )
        for (y in listOf(bottom, top)) {
            WorldRenderUtil.emitPolyline(primitives, corners.map { (x, z) -> Vec3(x, y, z) }, color, closed = true)
        }
        for (offset in 0..GardenPlotsLogic.PLOT_SIZE step POST_SPACING) {
            for ((x, z) in listOf(
                area.minX + offset to area.minZ, area.minX + offset to area.maxZ,
                area.minX to area.minZ + offset, area.maxX to area.minZ + offset,
            )) {
                primitives.addLine(Vec3(x.toDouble(), bottom, z.toDouble()), Vec3(x.toDouble(), top, z.toDouble()), color, 1.5f)
            }
        }
    }

    private fun plotLabel(area: PlotArea): String {
        val pests = PlotsWidget.knownPests(area.plot)
        val name = if (area.plot == PlotsWidgetLogic.BARN) "barn" else "plot ${area.plot}"
        return if (pests == null) "$name has pests" else "$name, $pests pests"
    }

    private fun infestedPlots(): List<String> =
        if (PestTracker.enabled) PestTracker.infestedPlots else GardenParsers.pests(GsmMod.skyBlock.tabLines).plots.orEmpty()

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

    private fun clear() {
        particleTap.detach()
        resetGuess()
        attackWasDown = false
    }

    private const val NO_PESTS = "There are not any Pests on your Garden right now! Keep farming!"
    private const val TRAIL_WINDOW_MS = 5_000L
    private const val GUESS_LIFETIME_MS = 20_000L
    private const val ARRIVED_DISTANCE = 8.0
    private const val BORDER_BELOW = 3
    private const val BORDER_HEIGHT = 10
    private const val POST_SPACING = 8
    private const val BEACON_HEIGHT = 60.0
    private const val LABEL_HEIGHT = 12.0
    private const val GUESS_COLOR = 0xFFFF55
}
