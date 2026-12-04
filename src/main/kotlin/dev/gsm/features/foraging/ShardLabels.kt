package dev.gsm.features.foraging

import dev.gsm.GsmMod
import dev.gsm.core.event.ClientTickEvent
import dev.gsm.core.event.ServerDisconnectEvent
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockIsland
import dev.gsm.core.skyblock.SkyBlockItemUtil
import dev.gsm.ui.hud.HudText
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.entity.Display
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.phys.Vec3

@GsmFeature
internal object ShardLabels : Feature(
    "shard_labels", "Shard Labels", "labels critter capsules and floor drop shards", Category.HUNTING,
    defaultEnabled = true,
) {
    private val capsuleLabels = toggle("critter_capsule_labels", "Critter Capsule Labels", true)
    private val floorDropLabels = toggle("floor_drop_labels", "Floor Drop Labels", true)

    private class WorldLabel(val anchor: Entity?, val position: Vec3, val text: String, val color: Int) {
        fun positionAt(tickDelta: Float): Vec3 = anchor?.getPosition(tickDelta)?.add(0.0, anchor.bbHeight + LABEL_LIFT, 0.0) ?: position
    }

    @Volatile
    private var labels: List<WorldLabel> = emptyList()
    private var ticks = 0

    private val labelIslands = ForagingLogic.skyBlockIslands + SkyBlockIsland.CRITTER_SAFARI

    init {
        listen<ClientTickEvent>(GsmMod.events) { tick(it.client) }
        GsmMod.events.subscribe<WorldRenderEvent>(islandScope = labelIslands, enabledCheck = { enabled }, handler = ::render)
        GsmMod.events.subscribe<WorldChangeEvent> { clear() }
        GsmMod.events.subscribe<ServerDisconnectEvent> { clear() }
    }

    override fun onDisable() = clear()

    private fun clear() {
        labels = emptyList()
        ticks = 0
    }

    private fun tick(client: Minecraft) {
        if (!GsmMod.skyBlock.inSkyBlock || GsmMod.skyBlock.island !in labelIslands) {
            clear()
            return
        }
        if (ticks++ % SCAN_INTERVAL != 0) return
        val level = client.level
        val player = client.player
        if (level == null || player == null) {
            clear()
            return
        }
        labels = if (capsuleLabels.value || floorDropLabels.value) scanLabels(level, player) else emptyList()
    }

    private fun scanLabels(level: ClientLevel, player: LocalPlayer): List<WorldLabel> {
        val area = player.boundingBox.inflate(LABEL_RANGE)
        val displays = level.getEntitiesOfClass(Display.ItemDisplay::class.java, area) { !it.itemStack.isEmpty }
        return buildList {
            if (capsuleLabels.value) {
                for (display in displays) {
                    capsuleLabel(display, display.itemStack, player)?.let(::add)
                }
                for (item in level.getEntitiesOfClass(ItemEntity::class.java, area) { it.isAlive }) {
                    capsuleLabel(item, item.item, player)?.let(::add)
                }
            }
            if (floorDropLabels.value) {
                val strings = displays.filter { it.itemStack.`is`(Items.STRING) }.map { BlockCoord(it.blockX, it.blockY, it.blockZ) to it }
                for (block in HuntingLogic.floorDropBlocks(strings.map { it.first })) {
                    if (strings.none { (coord, display) -> coord == block && player.hasLineOfSight(display) }) continue
                    add(WorldLabel(null, Vec3(block.x + 0.5, block.y + 1.0 + LABEL_LIFT, block.z + 0.5), FLOOR_DROP_LABEL, HudText.YELLOW))
                }
            }
        }
    }

    private fun capsuleLabel(entity: Entity, stack: ItemStack, player: LocalPlayer): WorldLabel? {
        val text = HuntingLogic.capsuleLabel(SkyBlockItemUtil.metadata(stack).id) ?: return null
        if (!player.hasLineOfSight(entity)) return null
        return WorldLabel(entity, entity.position(), text, HudText.AQUA)
    }

    private fun render(event: WorldRenderEvent) {
        val shown = labels
        if (shown.isEmpty()) return
        val camera = WorldRenderUtil.cameraPos(event.context)
        WorldRenderUtil.drawGizmos(event.context) {
            for (label in shown) {
                val at = label.positionAt(event.tickDelta)
                WorldRenderUtil.emitDistanceText(this, camera, at.x, at.y, at.z, label.text, label.color)
            }
        }
    }

    private const val SCAN_INTERVAL = 4
    private const val LABEL_RANGE = 48.0
    private const val LABEL_LIFT = 0.6
    private const val FLOOR_DROP_LABEL = "floor drop"
}
