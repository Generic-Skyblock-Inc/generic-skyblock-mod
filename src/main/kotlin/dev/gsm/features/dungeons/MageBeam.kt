package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.EntityRenderCheck
import dev.gsm.core.event.ParticleSpawnCheck
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.util.ARGB
import net.minecraft.world.entity.animal.sheep.Sheep
import net.minecraft.world.phys.Vec3
import kotlin.math.roundToInt

@GsmFeature
internal object MageBeam : Feature(
    "mage_beam", "Mage Beam", "replaces mage beam particles with a fading line", Category.DUNGEONS,
    islands = setOf(SkyBlockIsland.CATACOMBS),
) {
    private val lineWidth = group("Display") { slider("line_width", "Line Width", 3.0, 1.0..8.0) }
    private val durationMs = group("Display") { slider("duration_ms", "Duration (ms)", 900.0, 200.0..3000.0) }
    private val fade = group("Display") { toggle("fade", "Fade Out", true) }
    private val beamColor = group("Display") { color("beam_color", "Beam Color", 0xFF55FFFF.toInt()) }
    private val cancelBeam = group("Hide Vanilla") { toggle("cancel_beam", "Hide Vanilla Beam Particles") }
    private val hideSheep = group("Hide Vanilla") { toggle("hide_sheep", "Hide Guided Sheep") }

    private val tracker = MageBeamTracker()

    init {
        listen<ParticleSpawnCheck>(GsmMod.events) { check ->
            if (check.particle.type != ParticleTypes.FIREWORK) return@listen
            val player = Minecraft.getInstance().player ?: return@listen
            val eye = player.eyePosition
            val look = player.lookAngle
            val point = Vec3(check.x, check.y, check.z)
            if (tracker.observeParticle(eye, look, point, nowMs()) && cancelBeam.value) {
                check.cancel()
            }
        }
        listen<EntityRenderCheck>(GsmMod.events) { check ->
            if (!hideSheep.value || check.entity !is Sheep) return@listen
            val progress = DungeonState.progress
            val inThornBoss = progress?.bossEntered == true &&
                (progress.floor == DungeonFloor.F4 || progress.floor == DungeonFloor.M4)
            if (!inThornBoss) check.hide()
        }
        listen<WorldRenderEvent>(GsmMod.events) { event ->
            val now = nowMs()
            val maxAge = durationMs.value.toLong().coerceAtLeast(100L)
            val beams = tracker.active(now, maxAge)
            if (beams.isEmpty()) return@listen
            val baseColor = ARGB.opaque(beamColor.value)
            val width = lineWidth.value.toFloat()
            WorldRenderUtil.drawGizmos(event.context) {
                for (beam in beams) {
                    val alpha = if (fade.value) {
                        ((1.0 - (now - beam.createdAt).toDouble() / maxAge).coerceIn(0.05, 1.0) * 255.0).roundToInt()
                    } else 255
                    WorldRenderUtil.emitPolyline(this, listOf(beam.from, beam.to), ColorUtil.withAlpha(baseColor, alpha), lineWidth = width)
                }
            }
        }
        GsmMod.events.subscribe<WorldChangeEvent> { tracker.clear() }
    }

    override fun onDisable() = tracker.clear()
}

internal data class BeamRay(val from: Vec3, val to: Vec3, val createdAt: Long, var maxDistSq: Double)

internal class MageBeamTracker {
    private val rays = ArrayDeque<BeamRay>()

    fun observeParticle(eye: Vec3, look: Vec3, point: Vec3, nowMs: Long): Boolean {
        val toPoint = point.subtract(eye)
        val distSq = toPoint.lengthSqr()
        if (distSq < 0.25 || distSq > MAX_BEAM_RANGE_SQ) return false
        val along = toPoint.dot(look)
        if (along <= 0.0) return false
        val closest = eye.add(look.scale(along))
        if (closest.distanceToSqr(point) > MAX_LATERAL_ERR_SQ) return false

        val last = rays.lastOrNull()
        if (last != null && nowMs - last.createdAt <= BURST_WINDOW_MS) {
            if (distSq > last.maxDistSq) {
                rays.removeLast()
                rays.addLast(last.copy(to = point, maxDistSq = distSq))
            }
        } else {
            val origin = eye.add(look.scale(0.6))
            rays.addLast(BeamRay(origin, point, nowMs, distSq))
            while (rays.size > MAX_RAYS) rays.removeFirst()
        }
        return true
    }

    fun active(nowMs: Long, maxAgeMs: Long): List<BeamRay> {
        while (rays.isNotEmpty() && nowMs - rays.first().createdAt > maxAgeMs) rays.removeFirst()
        return rays.toList()
    }

    fun clear() = rays.clear()

    private companion object {
        const val BURST_WINDOW_MS = 65L
        const val MAX_BEAM_RANGE_SQ = 64.0 * 64.0
        const val MAX_LATERAL_ERR_SQ = 1.25 * 1.25
        const val MAX_RAYS = 16
    }
}
