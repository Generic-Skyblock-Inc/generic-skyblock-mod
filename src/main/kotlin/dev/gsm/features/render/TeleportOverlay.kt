package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.BlockOutlineEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.StringTag
import net.minecraft.util.ARGB
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.level.block.AbstractBannerBlock
import net.minecraft.world.level.block.AbstractSkullBlock
import net.minecraft.world.level.block.BasePressurePlateBlock
import net.minecraft.world.level.block.CarpetBlock
import net.minecraft.world.level.block.DiodeBlock
import net.minecraft.world.level.block.FlowerPotBlock
import net.minecraft.world.level.block.LadderBlock
import net.minecraft.world.level.block.LanternBlock
import net.minecraft.world.level.block.SignBlock
import net.minecraft.world.level.block.SnowLayerBlock
import net.minecraft.world.level.block.VineBlock
import net.minecraft.world.level.block.piston.PistonHeadBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.shapes.VoxelShape
import kotlin.math.ceil
import kotlin.math.max

@GsmFeature
internal object TeleportOverlay : Feature(
    "teleport_overlay", "Teleport Overlay", "marks where your teleport lands", Category.RENDER,
) {
    private val transmission = dropdown(
        "transmission", "AOTE and AOTV", TransmissionOverlay.entries.map { it.label }, TransmissionOverlay.ETHERWARP.label,
    )
    private val witherImpact = toggle("wither_impact", "Wither Impact", true)
    private val sinseeker = toggle("sinseeker_scythe", "Sinseeker Scythe", true)
    private val leech = toggle("aspect_of_the_leech", "Aspect of the Leech", true)
    private val tint = color("color", "Color", 0xFF7DD3FC.toInt())
    private val failTint = color("fail_color", "Fail Color", 0xFFF87171.toInt())

    init {
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<BlockOutlineEvent>(GsmMod.events, handler = ::hideOutlineUnderTarget)
    }

    private fun render(event: WorldRenderEvent) {
        val target = currentTarget(event.tickDelta) ?: return
        val color = ARGB.opaque(if (target.valid) tint.value else failTint.value)
        val block = target.block
        WorldRenderUtil.drawGizmos(event.context) {
            WorldRenderUtil.emitBlockBox(this, block.x, block.y, block.z, color, ColorUtil.withAlpha(color, 0x40))
        }
    }

    private fun hideOutlineUnderTarget(event: BlockOutlineEvent) {
        val block = currentTarget(event.tickDelta)?.block ?: return
        if (event.pos.x == block.x && event.pos.y == block.y && event.pos.z == block.z) event.hide()
    }

    private fun currentTarget(tickDelta: Float): TeleportTarget? {
        val client = Minecraft.getInstance()
        val player = client.player ?: return null
        val level = client.level ?: return null
        val ability = TeleportItems.ability(player.mainHandItem, player.isShiftKeyDown) ?: return null
        val shown = when (ability.kind) {
            TeleportKind.INSTANT_TRANSMISSION, TeleportKind.ETHER_TRANSMISSION ->
                TransmissionOverlay.fromLabel(transmission.value).shows(ability.kind)
            TeleportKind.SINRECALL_TRANSMISSION -> sinseeker.value
            TeleportKind.WITHER_IMPACT -> witherImpact.value
            TeleportKind.WEIRD_TRANSMISSION -> leech.value
        }
        if (!shown) return null
        val feet = player.getPosition(tickDelta)
        val look = player.getViewVector(tickDelta)
        val eyeY = feet.y + TeleportLogic.eyeHeight(player.isShiftKeyDown)
        return TeleportLogic.target(
            ability, feet.x, eyeY, feet.z, look.x, look.y, look.z, TeleportItems.blocks(level),
        )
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

    fun blocks(level: ClientLevel): TeleportBlocks = object : TeleportBlocks {
        private val position = BlockPos.MutableBlockPos()

        private fun state(x: Int, y: Int, z: Int) = level.getBlockState(position.set(x, y, z))

        override fun etherwarp(x: Int, y: Int, z: Int): EtherwarpBlock {
            val state = state(x, y, z)
            return TeleportBlockRules.etherwarp(state, state.getCollisionShape(level, position))
        }

        override fun standHeight(x: Int, y: Int, z: Int): Int =
            TeleportBlockRules.standHeight(state(x, y, z).getCollisionShape(level, position))

        override fun transmissionPassable(x: Int, y: Int, z: Int): Boolean {
            val state = state(x, y, z)
            return TeleportBlockRules.transmissionPassable(state, state.getCollisionShape(level, position))
        }
    }
}

internal object TeleportBlockRules {
    private const val MAX_PASSABLE_SNOW_LAYERS = 3

    fun etherwarp(state: BlockState, collision: VoxelShape): EtherwarpBlock = when (state.block) {
        is AbstractSkullBlock, is FlowerPotBlock, is LadderBlock, is VineBlock -> EtherwarpBlock.RAY_ONLY
        is SignBlock, is AbstractBannerBlock, is BasePressurePlateBlock -> EtherwarpBlock.SOLID
        is DiodeBlock, is PistonHeadBlock, is SnowLayerBlock, is LanternBlock -> EtherwarpBlock.OPEN
        else -> if (collision.isEmpty) EtherwarpBlock.OPEN else EtherwarpBlock.SOLID
    }

    fun standHeight(collision: VoxelShape): Int =
        if (collision.isEmpty) 1 else max(1, ceil(collision.max(Direction.Axis.Y)).toInt())

    fun transmissionPassable(state: BlockState, collision: VoxelShape): Boolean = when (state.block) {
        is CarpetBlock, is FlowerPotBlock -> true
        is SnowLayerBlock -> state.getValue(SnowLayerBlock.LAYERS) <= MAX_PASSABLE_SNOW_LAYERS
        else -> collision.isEmpty
    }
}
