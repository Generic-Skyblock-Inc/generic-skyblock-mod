package dev.gsm.features.farming

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ParticleSpawnCheck
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.features.farming.WateringHelperLogic.Run
import dev.gsm.features.farming.WateringHelperLogic.WaterLevel
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.core.component.DataComponents
import net.minecraft.core.particles.ParticleType
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.Style
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.item.ItemStack
import java.util.Optional

@GsmFeature
internal object WateringHelper : Feature(
    "watering_helper", "Greenhouse Watering", "clearer greenhouse water levels", Category.FARMING, setOf(SkyBlockIsland.GARDEN),
) {
    private val waterLabels = toggle("water_labels", "Water Level Labels", true)
    private val hideParticles = toggle("hide_watering_particles", "Hide Watering Can Particles")

    private class WaterBar(val stand: ArmorStand, val level: WaterLevel)

    @Volatile
    private var bars: List<WaterBar> = emptyList()
    private var holdingCan = false
    private var ticks = 0
    private val wateringParticles = setOf<ParticleType<*>>(ParticleTypes.DRIPPING_WATER, ParticleTypes.ENTITY_EFFECT)

    init {
        listen<ClientTickEvent>(GsmMod.events) { event ->
            if (ticks++ % SCAN_TICKS == 0) tick(event.client)
        }
        listen<ParticleSpawnCheck>(GsmMod.events) { event ->
            if (hideParticles.value && holdingCan && event.particle.type in wateringParticles) event.cancel()
        }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        bars = emptyList()
        holdingCan = false
    }

    private fun tick(client: Minecraft) {
        val player = client.player
        val level = client.level
        if (player == null || level == null) {
            clear()
            return
        }
        holdingCan = isWateringCan(player.mainHandItem)
        bars = if (!waterLabels.value) emptyList() else {
            level.getEntitiesOfClass(ArmorStand::class.java, player.boundingBox.inflate(SCAN_RANGE)) { it.hasCustomName() }
                .mapNotNull { stand ->
                    val water = stand.customName?.let(::waterLevel) ?: return@mapNotNull null
                    if (player.hasLineOfSight(stand)) WaterBar(stand, water) else null
                }
        }
    }

    private fun isWateringCan(stack: ItemStack): Boolean =
        stack.get(DataComponents.CUSTOM_DATA)?.copyTag()?.contains(WateringHelperLogic.WATERING_CAN_KEY) == true

    private fun waterLevel(name: Component): WaterLevel? {
        val runs = mutableListOf<Run>()
        name.visit({ style, text ->
            runs += Run(text, style.color?.value)
            Optional.empty<Unit>()
        }, Style.EMPTY)
        return WateringHelperLogic.level(runs)
    }

    private fun render(event: WorldRenderEvent) {
        val shown = bars
        if (shown.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for (bar in shown) {
                if (!bar.stand.isAlive) continue
                val at = bar.stand.getPosition(event.tickDelta)
                WorldRenderUtil.emitDistanceText(
                    this, camera, at.x, at.y + bar.stand.bbHeight + LABEL_LIFT, at.z,
                    WateringHelperLogic.label(bar.level), WateringHelperLogic.color(bar.level),
                )
            }
        }
    }

    private const val SCAN_TICKS = 10
    private const val SCAN_RANGE = 24.0
    private const val LABEL_LIFT = 0.5
}
