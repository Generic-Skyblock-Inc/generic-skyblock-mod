package dev.gsm.core.event

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.client.sounds.WeighedSoundEvents
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Relative
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.TooltipFlag
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.BlockHitResult
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.phys.Vec3
import net.minecraft.world.phys.shapes.VoxelShape

interface GsmEvent

data class ClientTickEvent(val client: Minecraft) : GsmEvent

data object ServerTickEvent : GsmEvent

data class SoundPacketEvent(
    val id: Identifier,
    val source: SoundSource,
    val x: Double,
    val y: Double,
    val z: Double,
    val volume: Float,
    val pitch: Float,
) : GsmEvent

data class BlockUpdateEvent(val pos: BlockPos, val oldState: BlockState, val newState: BlockState) : GsmEvent

data class ServerTeleportEvent(
    val x: Double,
    val y: Double,
    val z: Double,
    val yRot: Float,
    val xRot: Float,
    val relatives: Set<Relative>,
) : GsmEvent {
    fun resolvedPosition(current: Vec3): Vec3 = Vec3(
        if (Relative.X in relatives) current.x + x else x,
        if (Relative.Y in relatives) current.y + y else y,
        if (Relative.Z in relatives) current.z + z else z,
    )

    fun resolvedYRot(current: Float): Float = if (Relative.Y_ROT in relatives) current + yRot else yRot

    fun resolvedXRot(current: Float): Float = if (Relative.X_ROT in relatives) current + xRot else xRot
}

data class ChatMessageEvent(val plain: String, val formatted: Component, val actionbar: Boolean) : GsmEvent

class ChatReceiveCheck(val message: ChatMessageEvent) : GsmEvent {
    var hidden = false
        private set

    fun hide() {
        hidden = true
    }
}

data class ScoreboardUpdateEvent(val title: String, val lines: List<String>, val styledLines: List<String> = lines) : GsmEvent

data class TabListUpdateEvent(val lines: List<String>, val styledLines: List<String> = lines) : GsmEvent

internal data class SkyBlockTextUpdateEvent(val sidebarChanged: Boolean, val tabChanged: Boolean) : GsmEvent

data class WorldChangeEvent(val previous: ClientLevel?, val current: ClientLevel?) : GsmEvent

data object ServerDisconnectEvent : GsmEvent

data class HudRenderEvent(val graphics: GuiGraphicsExtractor, val tickDelta: Float) : GsmEvent

data class ContainerRenderEvent(
    val screen: AbstractContainerScreen<*>,
    val graphics: GuiGraphicsExtractor,
    val mouseX: Int,
    val mouseY: Int,
    val tickDelta: Float,
) : GsmEvent {
    data class BeforeSlots(
        val screen: AbstractContainerScreen<*>,
        val graphics: GuiGraphicsExtractor,
        val mouseX: Int,
        val mouseY: Int,
        val tickDelta: Float,
    ) : GsmEvent
}

class ContainerSlotDisplayEvent(
    val screen: AbstractContainerScreen<*>,
    val slot: Slot,
    val stack: ItemStack,
) : GsmEvent {
    var display: ItemStack = stack
}

data class TooltipEvent(
    val stack: ItemStack,
    val context: Item.TooltipContext,
    val flags: TooltipFlag,
    val lines: MutableList<Component>,
) : GsmEvent

data class WorldRenderEvent(val context: LevelRenderContext, val tickDelta: Float) : GsmEvent

class ChatDecorateEvent(val clean: String, var component: Component) : GsmEvent

data class WindowFocusEvent(val focused: Boolean) : GsmEvent

class BlockOutlineEvent(val pos: BlockPos, val shape: VoxelShape, val tickDelta: Float) : GsmEvent {
    var hidden = false
        private set

    fun hide() {
        hidden = true
    }
}

data class SoundEvent(val sound: SoundInstance, val event: WeighedSoundEvents, val range: Float) : GsmEvent

data class KeyPressEvent(val key: KeyEvent) : GsmEvent {
    var claim = KeyClaim.NONE
        private set

    val consumed: Boolean get() = claim != KeyClaim.NONE

    fun consume() {
        if (claim == KeyClaim.NONE) claim = KeyClaim.KEY
    }

    fun consumeWithText() {
        claim = KeyClaim.KEY_AND_TEXT
    }
}

class BlockInteractEvent(val player: LocalPlayer, val hand: InteractionHand, val hit: BlockHitResult) : GsmEvent {
    var cancelled = false
        private set

    fun cancel() {
        cancelled = true
    }
}

class EntityInteractEvent(val player: Player, val entity: Entity, val hit: EntityHitResult, val hand: InteractionHand) : GsmEvent {
    var cancelled = false
        private set

    fun cancel() {
        cancelled = true
    }
}

class EntityAttackEvent(val player: Player, val entity: Entity) : GsmEvent {
    var cancelled = false
        private set

    fun cancel() {
        cancelled = true
    }
}

class ItemUseEvent(val player: Player, val hand: InteractionHand) : GsmEvent {
    var cancelled = false
        private set

    fun cancel() {
        cancelled = true
    }
}

class ContainerClickEvent(
    val containerId: Int,
    val slot: Int,
    val button: Int,
    val input: ContainerInput,
    val player: Player,
) : GsmEvent {
    var cancelled = false
        private set

    fun cancel() {
        cancelled = true
    }
}
