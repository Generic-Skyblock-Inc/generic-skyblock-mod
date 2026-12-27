package dev.gsm.features.render

import dev.gsm.GsmMod
import dev.gsm.core.event.BlockOutlineEvent
import dev.gsm.core.event.ItemUseEvent
import dev.gsm.core.event.SoundPlayCheck
import dev.gsm.core.event.WorldChangeEvent
import dev.gsm.core.event.WorldRenderEvent
import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import dev.gsm.core.skyblock.SkyBlockItemData
import dev.gsm.util.ColorUtil
import dev.gsm.util.WorldRenderUtil
import dev.gsm.util.nowMs
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.StringTag
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.InteractionHand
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
import kotlin.math.roundToInt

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
    private val failTint = color("fail_color", "Fail Color", 0xFFF87171.toInt(), visibleWhen = { !hideInvalid.value })
    private val boxStyle = group("Style") {
        dropdown("box_style", "Box Style", listOf("Both", "Outline", "Filled"), "Both")
    }
    private val useBlockShape = group("Style") { toggle("use_block_shape", "Use Block Shape") }
    private val lineWidth = group("Style") { slider("line_width", "Line Width", 2.0, 1.0..6.0, visibleWhen = { boxStyle.value != "Filled" }) }
    private val fillAlpha = group("Style") { slider("fill_alpha", "Fill Opacity (%)", 25.0, 0.0..100.0, visibleWhen = { boxStyle.value != "Outline" }) }
    private val hideInvalid = group("Style") { toggle("hide_invalid", "Hide Invalid Targets") }
    private val legacySneakHeight = group("Style") {
        toggle("legacy_sneak_height", "1.8 Sneak Eye Height").describedAs("uses 1.54 eye height instead of 1.27 while sneaking")
    }
    private val customSound = group("Sound") { toggle("custom_sound", "Custom Etherwarp Sound") }
    private val soundId = group("Sound") {
        text("sound_id", "Sound ID", "minecraft:entity.experience_orb.pickup", visibleWhen = { customSound.value })
    }
    private val soundVolume = group("Sound") {
        slider("sound_volume", "Volume", 0.8, 0.0..2.0, visibleWhen = { customSound.value })
    }
    private val soundPitch = group("Sound") {
        slider("sound_pitch", "Pitch", 1.2, 0.5..2.0, visibleWhen = { customSound.value })
    }

    private val etherwarpUseWindow = TeleportUseWindow(350L)

    init {
        listen<WorldRenderEvent>(GsmMod.events, handler = ::render)
        listen<BlockOutlineEvent>(GsmMod.events, handler = ::hideOutlineUnderTarget)
        listen<ItemUseEvent>(GsmMod.events) { event ->
            if (!customSound.value || event.hand != InteractionHand.MAIN_HAND) return@listen
            val ability = TeleportItems.ability(event.player.mainHandItem, event.player.isShiftKeyDown) ?: return@listen
            if (ability.kind == TeleportKind.ETHER_TRANSMISSION) etherwarpUseWindow.use(nowMs())
        }
        listen<SoundPlayCheck>(GsmMod.events) { event ->
            if (!customSound.value) return@listen
            val id = event.sound.identifier.toString()
            if (id != "minecraft:entity.ender_dragon.growl" && id != "minecraft:entity.enderman.teleport") return@listen
            if (!etherwarpUseWindow.consume(nowMs())) return@listen
            event.cancel()
            playCustomSound()
        }
        GsmMod.events.subscribe<WorldChangeEvent> { etherwarpUseWindow.clear() }
    }

    fun aimEyeHeight(sneaking: Boolean): Double = TeleportLogic.eyeHeight(sneaking, legacySneakHeight.value)

    private fun playCustomSound() {
        val player = Minecraft.getInstance().player ?: return
        val parsed = Identifier.tryParse(soundId.value.trim())
        val sound = parsed?.let { BuiltInRegistries.SOUND_EVENT.getOptional(it).orElse(null) } ?: SoundEvents.EXPERIENCE_ORB_PICKUP
        player.playSound(sound, soundVolume.value.toFloat(), soundPitch.value.toFloat())
    }

    private fun render(event: WorldRenderEvent) {
        val target = currentTarget(event.tickDelta) ?: return
        if (!target.valid && hideInvalid.value) return
        val baseColor = ARGB.opaque(if (target.valid) tint.value else failTint.value)
        val alphaByte = (fillAlpha.value / 100.0 * 255.0).roundToInt().coerceIn(0, 255)
        val stroke = if (boxStyle.value == "Filled") 0 else baseColor
        val fill = if (boxStyle.value == "Outline" || alphaByte == 0) 0 else ColorUtil.withAlpha(baseColor, alphaByte)
        val width = lineWidth.value.toFloat()
        val block = target.block
        val level = Minecraft.getInstance().level
        val pos = BlockPos(block.x, block.y, block.z)
        val boxes = if (useBlockShape.value && level != null) {
            level.getBlockState(pos).getShape(level, pos).toAabbs().map { it.move(pos) }
        } else emptyList()
        WorldRenderUtil.drawGizmos(event.context) {
            if (boxes.isNotEmpty()) {
                for (aabb in boxes) WorldRenderUtil.emitBox(this, aabb, stroke, fill, width)
            } else {
                WorldRenderUtil.emitBlockBox(this, block.x, block.y, block.z, stroke, fill, width)
            }
        }
    }

    private fun hideOutlineUnderTarget(event: BlockOutlineEvent) {
        val target = currentTarget(event.tickDelta) ?: return
        if (!target.valid && hideInvalid.value) return
        val block = target.block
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
        val feet = SmoothTeleport.predictedFeet(player) ?: player.getPosition(tickDelta)
        val look = player.getViewVector(tickDelta)
        val eyeY = feet.y + aimEyeHeight(player.isCrouching)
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
        val customData = SkyBlockItemData.component(stack)
        if (customData !== lastCustomData) {
            lastCustomData = customData
            val custom = customData?.let(SkyBlockItemData::tag)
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
        is SignBlock, is AbstractBannerBlock, is BasePressurePlateBlock, is CarpetBlock -> EtherwarpBlock.FOOT_SOLID
        is SnowLayerBlock -> if (state.getValue(SnowLayerBlock.LAYERS) <= 1) EtherwarpBlock.OPEN else EtherwarpBlock.SOLID
        is DiodeBlock, is PistonHeadBlock, is LanternBlock -> EtherwarpBlock.OPEN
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
