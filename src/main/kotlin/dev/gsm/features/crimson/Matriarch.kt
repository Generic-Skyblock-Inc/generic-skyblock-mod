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
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.util.ARGB
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.monster.cubemob.Slime
import net.minecraft.world.item.Items
import net.minecraft.world.phys.AABB

@GsmFeature
internal object Matriarch : Feature(
    "matriarch", "Matriarch", "highlights heavy pearls", Category.CRIMSON,
    islands = setOf(SkyBlockIsland.CRIMSON_ISLE), defaultEnabled = true,
) {
    private const val SCAN_RANGE = 64.0
    private const val SCAN_INTERVAL = 5

    private val pearlColor = color("pearl_color", "Pearl Color", 0xFF7EFF29.toInt())

    private var scanDelay = 0

    @Volatile
    private var pearls = emptyList<Slime>()

    init {
        listen<ClientTickEvent>(GsmMod.events, handler = ::onTick)
        listen<WorldRenderEvent>(GsmMod.events, handler = ::renderPearls)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        scanDelay = 0
        pearls = emptyList()
    }

    private fun onTick(event: ClientTickEvent) {
        val level = event.client.level ?: return
        val player = event.client.player ?: return
        if (scanDelay-- > 0) return
        scanDelay = SCAN_INTERVAL - 1
        pearls = if (GsmMod.skyBlock.area == MatriarchPearls.AREA) {
            findPearls(level, AABB.ofSize(player.position(), 2 * SCAN_RANGE, 2 * SCAN_RANGE, 2 * SCAN_RANGE))
        } else {
            emptyList()
        }
    }

    private fun findPearls(level: ClientLevel, area: AABB): List<Slime> {
        val slimes = level.getEntitiesOfClass(Slime::class.java, area) { it.isAlive }
        if (slimes.isEmpty()) return emptyList()
        val stands = level.getEntitiesOfClass(ArmorStand::class.java, area) { it.getItemBySlot(EquipmentSlot.HEAD).`is`(Items.PLAYER_HEAD) }
        val found = slimes.filter { slime -> stands.any { it.boundingBox.intersects(slime.boundingBox) } }
        return MatriarchPearls.route(found) { it.y }
    }

    private fun renderPearls(event: WorldRenderEvent) {
        val current = pearls
        if (current.isEmpty()) return
        val fill = ARGB.opaque(pearlColor.value)
        WorldRenderUtil.drawGizmos(event.context) {
            for (slime in current) {
                if (!slime.isAlive) continue
                val position = slime.getPosition(event.tickDelta)
                WorldRenderUtil.emitBox(this, slime.boundingBox.move(position.subtract(slime.position())).inflate(1.0), fill,
                    ColorUtil.withAlpha(fill, 0x72))
            }
        }
    }
}
