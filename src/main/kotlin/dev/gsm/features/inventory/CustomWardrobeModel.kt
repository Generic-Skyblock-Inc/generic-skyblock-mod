package dev.gsm.features.inventory

import dev.gsm.features.render.NoRender
import dev.gsm.util.ContainerPanelBounds
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.player.LocalPlayer
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.core.component.DataComponents
import net.minecraft.util.Mth
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.player.PlayerModelPart
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.AbstractSkullBlock
import org.joml.Quaternionf
import org.joml.Vector3f
import kotlin.math.atan

internal object CustomWardrobeModel {
    private const val PLAYER_WIDTH = .6f
    private const val PLAYER_HEIGHT = 1.8f
    private const val SHOWN_WIDTH = 1.2f
    private const val SHOWN_HEIGHT = 2.2f
    private const val CENTER_OFFSET = .0625f
    private const val LOOK_DISTANCE = 60f
    private const val BODY_TURN = 12f
    private const val HEAD_TURN = 16f
    private const val TILT = 10f
    private const val NO_ENTITY = -1

    fun draw(graphics: GuiGraphicsExtractor, player: LocalPlayer, armor: List<ItemStack>, box: ContainerPanelBounds, mouseX: Int, mouseY: Int) {
        val lookX = atan((box.x + box.width / 2f - mouseX) / LOOK_DISTANCE)
        val lookY = atan((box.y + box.height / 2f - mouseY) / LOOK_DISTANCE)
        val state = avatar(player).apply {
            bodyRot = 180f + lookX * BODY_TURN
            yRot = lookX * HEAD_TURN
            xRot = -lookY * TILT
        }
        wear(state, player, armor)
        val camera = Quaternionf().rotateX(lookY * TILT * Mth.DEG_TO_RAD)
        val rotation = Quaternionf().rotateZ(Mth.PI).mul(camera)
        val scale = minOf(box.width / SHOWN_WIDTH, box.height / SHOWN_HEIGHT)
        val center = Vector3f(0f, PLAYER_HEIGHT / 2 + CENTER_OFFSET, 0f)
        graphics.entity(state, scale, center, rotation, camera, box.x, box.y, box.x + box.width, box.y + box.height)
    }

    private fun avatar(player: LocalPlayer) = AvatarRenderState().apply {
        entityType = EntityTypes.PLAYER
        id = player.id
        if (NoRender.hidesArmor(this)) id = NO_ENTITY
        skin = player.skin
        mainArm = player.mainArm
        boundingBoxWidth = PLAYER_WIDTH
        boundingBoxHeight = PLAYER_HEIGHT
        eyeHeight = player.eyeHeight
        showHat = player.isModelPartShown(PlayerModelPart.HAT)
        showJacket = player.isModelPartShown(PlayerModelPart.JACKET)
        showLeftPants = player.isModelPartShown(PlayerModelPart.LEFT_PANTS_LEG)
        showRightPants = player.isModelPartShown(PlayerModelPart.RIGHT_PANTS_LEG)
        showLeftSleeve = player.isModelPartShown(PlayerModelPart.LEFT_SLEEVE)
        showRightSleeve = player.isModelPartShown(PlayerModelPart.RIGHT_SLEEVE)
        showCape = false
    }

    private fun wear(state: AvatarRenderState, player: LocalPlayer, armor: List<ItemStack>) {
        val helmet = armor[0]
        val skull = (helmet.item as? BlockItem)?.block as? AbstractSkullBlock
        if (skull != null) {
            state.wornHeadType = skull.type
            state.wornHeadProfile = helmet.get(DataComponents.PROFILE)
        } else if (HumanoidArmorLayer.shouldRender(helmet, EquipmentSlot.HEAD)) {
            state.headEquipment = helmet
        } else {
            Minecraft.getInstance().itemModelResolver.updateForLiving(state.headItem, helmet, ItemDisplayContext.HEAD, player)
        }
        fun worn(stack: ItemStack, slot: EquipmentSlot) = if (HumanoidArmorLayer.shouldRender(stack, slot)) stack else ItemStack.EMPTY
        state.chestEquipment = worn(armor[1], EquipmentSlot.CHEST)
        state.legsEquipment = worn(armor[2], EquipmentSlot.LEGS)
        state.feetEquipment = worn(armor[3], EquipmentSlot.FEET)
    }
}
