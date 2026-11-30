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
import net.minecraft.nbt.StringTag
import net.minecraft.util.ARGB
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.CustomData

internal object TeleportOverlay : Feature(
    "teleport_overlay", "Teleport Overlay", "marks where your teleport lands", Category.RENDER,
) {
    private val instant = toggle("instant_transmission", "Instant transmission", true)
    private val ether = toggle("ether_transmission", "Etherwarp", true)
    private val witherImpact = toggle("wither_impact", "Wither impact", true)
    private val sinrecall = toggle("sinrecall_transmission", "sinrecall transmission", true)
    private val tint = color("color", "Color", 0xFF7DD3FC.toInt())

    init {
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
    }

    private fun render(event: WorldRenderEvent) {
        val client = Minecraft.getInstance()
        val player = client.player ?: return
        val level = client.level ?: return
        val ability = TeleportItems.ability(player.mainHandItem, player.isShiftKeyDown) ?: return
        val shown = when (ability.kind) {
            TeleportKind.INSTANT_TRANSMISSION -> instant.value
            TeleportKind.SINRECALL_TRANSMISSION -> sinrecall.value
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
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBlockBox(this, target.x, target.y, target.z, color, ColorUtil.withAlpha(color, 0x40))
        }
    }
}

internal object TeleportItems {
    private var lastCustomData: CustomData? = null
    private var lastId: String? = null
    private var lastTuned = 0
    private var lastEtherMerged = false
    private var lastAbilityScrolls = emptySet<String>()

    fun ability(stack: ItemStack, sneaking: Boolean): TeleportAbility? {
        val customData = stack.get(DataComponents.CUSTOM_DATA)
        if (customData !== lastCustomData) {
            lastCustomData = customData
            val custom = customData?.copyTag()
            lastId = custom?.getString("id")?.orElse(null)
            lastTuned = custom?.getInt("tuned_transmission")?.orElse(0) ?: 0
            lastEtherMerged = custom?.getInt("ethermerge")?.orElse(0) == 1
            lastAbilityScrolls = custom?.getListOrEmpty("ability_scroll")
                ?.mapNotNull { (it as? StringTag)?.value() }?.toSet().orEmpty()
        }
        return TeleportLogic.ability(lastId, lastTuned, lastEtherMerged, sneaking, lastAbilityScrolls)
    }

    fun passability(level: ClientLevel): BlockPassability {
        val position = BlockPos.MutableBlockPos()
        return BlockPassability { x, y, z ->
            position.set(x, y, z)
            level.getBlockState(position).getCollisionShape(level, position).isEmpty
        }
    }
}
