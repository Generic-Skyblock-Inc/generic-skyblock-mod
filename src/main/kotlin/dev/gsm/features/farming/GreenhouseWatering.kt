package dev.gsm.features.farming

import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.skyblock.SkyBlockItemData
import dev.gsm.features.farming.GreenhouseWateringLogic.Run
import dev.gsm.features.farming.GreenhouseWateringLogic.WaterLevel
import dev.gsm.ui.hud.HudText
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.core.particles.ParticleOptions
import net.minecraft.core.particles.ParticleType
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.world.entity.decoration.ArmorStand
import java.util.Optional

internal class GreenhouseWatering {
    private class WaterBar(val stand: ArmorStand, val level: WaterLevel)

    @Volatile
    private var bars: List<WaterBar> = emptyList()
    private var holdingCan = false
    private var ticks = 0

    fun clear() {
        bars = emptyList()
        holdingCan = false
    }

    fun tick(client: Minecraft, labels: Boolean) {
        if (ticks++ % SCAN_TICKS != 0) return
        val player = client.player
        val level = client.level
        if (player == null || level == null) {
            clear()
            return
        }
        holdingCan = SkyBlockItemData.tag(player.mainHandItem)?.contains(GreenhouseWateringLogic.WATERING_CAN_KEY) == true
        bars = if (!labels) emptyList() else {
            level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(SCAN_RANGE)) { it.hasCustomName() }
                .mapNotNull { stand ->
                    val water = stand.customName?.let(::waterLevel) ?: return@mapNotNull null
                    if (player.hasLineOfSight(stand)) WaterBar(stand, water) else null
                }
        }
    }

    fun isCanParticle(particle: ParticleOptions): Boolean = holdingCan && particle.type in canParticles

    fun render(event: WorldRenderEvent) {
        val shown = bars
        if (shown.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for (bar in shown) {
                if (!bar.stand.isAlive) continue
                val at = bar.stand.getPosition(event.tickDelta)
                WorldRenderUtil.emitDistanceText(
                    this, camera, at.x, at.y + bar.stand.bbHeight + LABEL_LIFT, at.z,
                    GreenhouseWateringLogic.label(bar.level), GreenhouseWateringLogic.color(bar.level),
                )
            }
        }
    }

    private fun waterLevel(name: Component): WaterLevel? {
        val runs = mutableListOf<Run>()
        name.visit({ style, text ->
            runs += Run(text, style.color?.value)
            Optional.empty<Unit>()
        }, Style.EMPTY)
        return GreenhouseWateringLogic.level(runs)
    }

    private companion object {
        const val SCAN_TICKS = 10
        const val SCAN_RANGE = 24.0
        const val LABEL_LIFT = 0.9
        val canParticles = setOf<ParticleType<*>>(ParticleTypes.DRIPPING_WATER, ParticleTypes.ENTITY_EFFECT)
    }
}

internal object GreenhouseWateringLogic {
    data class Run(val text: String, val rgb: Int?)
    data class WaterLevel(val filled: Int, val total: Int)

    const val WATERING_CAN_KEY = "water_level"
    private const val BAR = '|'
    private val emptyColors = setOf(0xAAAAAA, 0x555555)

    fun level(runs: List<Run>): WaterLevel? {
        val text = runs.joinToString("") { it.text }
        if (text.isEmpty() || text.any { it != BAR }) return null
        val filled = runs.filter { it.rgb !in emptyColors }.sumOf { it.text.length }
        return WaterLevel(filled, text.length)
    }

    fun label(level: WaterLevel): String = "water ${level.filled}/${level.total}"

    fun color(level: WaterLevel): Int {
        val fraction = level.filled.toDouble() / level.total
        return when {
            fraction < LOW -> HudText.RED
            fraction < HIGH -> HudText.YELLOW
            else -> HudText.AQUA
        }
    }

    private const val LOW = 0.34
    private const val HIGH = 0.67
}
