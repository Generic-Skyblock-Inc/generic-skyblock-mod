package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack
import net.minecraft.util.ARGB

internal object TeleportOverlay : Feature(
    "teleport_overlay", "Teleport Overlay", "marks where your teleport lands", Category.RENDER,
) {
    private val instant = toggle("instant_transmission", "Instant transmission", true)
    private val ether = toggle("ether_transmission", "Etherwarp", true)
    private val witherImpact = toggle("wither_impact", "Wither impact", true)
    private val tint = color("color", "Color", 0xFF7DD3FC.toInt())

    init {
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
    }

    private fun render(event: WorldRenderEvent) {
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val level = client.level ?: return
        val ability = TeleportItems.ability(player) ?: return
        val shown = when (ability.kind) {
            TeleportKind.INSTANT_TRANSMISSION -> instant.value
            TeleportKind.ETHER_TRANSMISSION -> ether.value
            TeleportKind.WITHER_IMPACT -> witherImpact.value
        }
        if (!shown) return
        val eye = player.getEyePosition(event.tickDelta)
        val look = player.getViewVector(event.tickDelta)
        val blocks = TeleportItems.passability(level)
        val eyeHeight = player.eyeHeight.toDouble()
        val target = TeleportLogic.target(ability, eye.x, eye.y, eye.z, look.x, look.y, look.z, eyeHeight, blocks) ?: return
        val color = ARGB.opaque(tint.value)
        WorldRenderUtil.drawGizmos(event.context, throughWalls = true) {
            WorldRenderUtil.emitBlockBox(this, target.x, target.y, target.z, color, ColorUtil.withAlpha(color, 0x40))
        }
    }
}

internal object TeleportItems {
    private var lastStack: ItemStack? = null
    private var lastId: String? = null
    private var lastTuned = 0
    private var lastEtherMerged = false

    fun ability(player: Player): TeleportAbility? {
        val stack = player.mainHandItem
        if (stack !== lastStack) {
            lastStack = stack
            val custom = stack.get(DataComponents.CUSTOM_DATA)?.copyTag()
            lastId = custom?.getString("id")?.orElse(null)
            lastTuned = custom?.getInt("tuned_transmission")?.orElse(0) ?: 0
            lastEtherMerged = custom?.getInt("ethermerge")?.orElse(0) == 1
        }
        return TeleportLogic.ability(lastId, lastTuned, lastEtherMerged, player.isShiftKeyDown)
    }

    fun passability(level: ClientLevel): BlockPassability {
        val position = BlockPos.MutableBlockPos()
        return BlockPassability { x, y, z ->
            position.set(x, y, z)
            level.getBlockState(position).getCollisionShape(level, position).isEmpty
        }
    }
}
