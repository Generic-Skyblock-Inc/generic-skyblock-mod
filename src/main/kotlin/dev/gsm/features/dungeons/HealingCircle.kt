package dev.gsm.features.dungeons

import dev.gsm.GsmMod
import dev.gsm.core.event.ParticleSpawnCheck
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.core.particles.ParticleType
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.util.ARGB

@GsmFeature
internal object HealingCircle : Feature(
    "healing_circle", "Healing Circle", "outlines healer circles", Category.DUNGEONS, setOf(SkyBlockIsland.CATACOMBS),
) {
    private val color = color("circle_color", "Circle Color", 0xFF55FF55.toInt())

    private val tracker = HealingCircleLogic.Tracker()
    private val circleParticles = setOf<ParticleType<*>>(ParticleTypes.HAPPY_VILLAGER, ParticleTypes.MYCELIUM)

    init {
        listen<ParticleSpawnCheck>(GsmMod.events) { event ->
            if (event.particle.type in circleParticles && HealingCircleLogic.isCircleHeight(event.y)) {
                tracker.add(event.x, event.y, event.z, nowMs())
            }
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { tracker.clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { tracker.clear() }
    }

    override fun onDisable() = tracker.clear()

    private fun render(event: WorldRenderEvent) {
        val circles = tracker.circles(nowMs())
        if (circles.isEmpty()) return
        val argb = ARGB.opaque(color.value)
        WorldRenderUtil.drawGizmos(event.context) {
            for (circle in circles) {
                WorldRenderUtil.emitCircle(this, circle.x, circle.y + RING_LIFT, circle.z, HealingCircleLogic.RADIUS, SEGMENTS, argb, 3f)
            }
        }
    }

    private const val SEGMENTS = 48
    private const val RING_LIFT = 0.05
}
