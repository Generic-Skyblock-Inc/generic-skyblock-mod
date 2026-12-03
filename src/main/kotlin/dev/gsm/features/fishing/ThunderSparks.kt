package dev.gsm.features.fishing

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.repo.SkullTextures
import dev.gsm.core.repo.SkyHanniRepo
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.phys.AABB

@GsmFeature
internal object ThunderSparks : Feature(
    "thunder_sparks", "Thunder Sparks", "highlights thunder sparks you can see", Category.FISHING, setOf(SkyBlockIsland.CRIMSON_ISLE),
) {
    private val sparkColor = color("color", "Color", 0xFFFFFF55.toInt())

    private var sparks = emptyList<ArmorStand>()
    private var ticks = 0

    init {
        listen<ClientTickEvent>(GsmMod.events) { if (ticks++ % SCAN_TICKS == 0) scan(it.client) }
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { sparks = emptyList() }
    }

    override fun onDisable() {
        sparks = emptyList()
    }

    private fun scan(client: Minecraft) {
        val player = client.player
        val level = client.level
        val skulls = SkyHanniRepo.skulls.value
        if (player == null || level == null || skulls == null) {
            sparks = emptyList()
            return
        }
        sparks = level.getEntitiesOfClass(ArmorStand::class.java, AABB.ofSize(player.position(), SCAN_SIZE, SCAN_SIZE, SCAN_SIZE)) { stand ->
            stand.isAlive && skulls.matches(SPARK_SKULL, SkullTextures.itemTextureHash(stand.getItemBySlot(EquipmentSlot.MAINHAND))) &&
                player.hasLineOfSight(stand)
        }
    }

    private fun render(event: WorldRenderEvent) {
        val shown = sparks.filter { it.isAlive }
        if (shown.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        val color = sparkColor.value
        WorldRenderUtil.drawGizmos(event.context) {
            for (spark in shown) {
                val at = spark.getPosition(event.tickDelta)
                val box = AABB(at.x - HALF_SIZE, at.y + HALF_SIZE, at.z - HALF_SIZE, at.x + HALF_SIZE, at.y + 3 * HALF_SIZE, at.z + HALF_SIZE)
                WorldRenderUtil.emitBox(this, box, color, ColorUtil.withAlpha(color, FILL_ALPHA))
                if (camera.distanceToSqr(at) < LABEL_RANGE * LABEL_RANGE) {
                    WorldRenderUtil.emitDistanceText(this, camera, at.x, at.y + LABEL_HEIGHT, at.z, "thunder spark", color)
                }
            }
        }
    }

    private const val SPARK_SKULL = "THUNDER_SPARK"
    private const val SCAN_TICKS = 5
    private const val SCAN_SIZE = 64.0
    private const val HALF_SIZE = 0.25
    private const val LABEL_RANGE = 10.0
    private const val LABEL_HEIGHT = 1.5
    private const val FILL_ALPHA = 0x50
}
