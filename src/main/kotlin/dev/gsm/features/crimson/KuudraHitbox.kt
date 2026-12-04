package dev.gsm.features.crimson

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.interpolatedBox
import net.minecraft.util.ARGB
import net.minecraft.world.entity.monster.cubemob.MagmaCube
import net.minecraft.world.phys.AABB

@GsmFeature
internal object KuudraHitbox : Feature(
    "kuudra_hitbox", "Kuudra Hitbox", "highlights kuudra", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.KUUDRA), defaultEnabled = true,
) {
    private const val KUUDRA_SIZE = 30
    private const val SCAN_RANGE = 200.0
    private const val SCAN_INTERVAL = 10

    private val kuudraColor = color("kuudra_color", "Kuudra Color", 0xFFF7510F.toInt())

    private var scanDelay = 0

    @Volatile
    private var kuudra: MagmaCube? = null

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        kuudra = null
        scanDelay = 0
    }

    private fun onTick(event: ClientTickEvent) {
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        if (scanDelay-- > 0) return
        scanDelay = SCAN_INTERVAL - 1
        val area = AABB.ofSize(player.position(), 2 * SCAN_RANGE, 2 * SCAN_RANGE, 2 * SCAN_RANGE)
        kuudra = level.getEntitiesOfClass(MagmaCube::class.java, area) { it.isAlive && it.size == KUUDRA_SIZE }
            .minByOrNull { it.distanceToSqr(player) }
    }

    private fun render(event: WorldRenderEvent) {
        val boss = kuudra?.takeIf { it.isAlive } ?: return
        val color = ARGB.opaque(kuudraColor.value)
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBox(this, boss.interpolatedBox(event.tickDelta), color, ColorUtil.withAlpha(color, 0x1C), lineWidth = 3f)
        }
    }
}
