package dev.gsm.features.general.profileviewer

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.PlayerFaceExtractor
import net.minecraft.client.model.HumanoidModel
import net.minecraft.client.renderer.PlayerSkinRenderCache
import net.minecraft.client.renderer.entity.state.AvatarRenderState
import net.minecraft.client.resources.DefaultPlayerSkin
import net.minecraft.core.component.DataComponents
import net.minecraft.util.LightCoordsUtil
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.entity.HumanoidArm
import net.minecraft.world.entity.Pose
import net.minecraft.world.entity.player.PlayerSkin
import net.minecraft.world.item.ItemDisplayContext
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.level.block.SkullBlock
import org.joml.Quaternionf
import org.joml.Vector3f
import java.util.UUID
import java.util.function.Supplier
import kotlin.math.atan

internal class ProfilePlayerModel {
    private var resolvedKey: String? = null
    private var skinLookup: Supplier<PlayerSkinRenderCache.RenderInfo>? = null
    private val renderState = AvatarRenderState()

    fun skin(uuidRaw: String?, name: String): PlayerSkin {
        val client = Minecraft.getInstance()
        val local = client.player?.takeIf { it.gameProfile.name().equals(name, ignoreCase = true) }
        if (local != null) return local.skin
        client.connection?.getPlayerInfo(name)?.skin?.let { return it }
        val key = "${uuidRaw.orEmpty()}:$name"
        if (resolvedKey != key) {
            resolvedKey = key
            skinLookup = createLookup(client, uuidRaw, name)
        }
        val lookedUp = try {
            skinLookup?.get()?.playerSkin()
        } catch (_: RuntimeException) {
            null
        }
        return lookedUp ?: parseUuid(uuidRaw)?.let(DefaultPlayerSkin::get) ?: DefaultPlayerSkin.getDefaultSkin()
    }

    fun extractFace(graphics: GuiGraphicsExtractor, skin: PlayerSkin, x: Float, y: Float, size: Float) {
        if (size <= 0f) return
        val pose = graphics.pose()
        pose.pushMatrix()
        try {
            pose.translate(x, y)
            val factor = size / FACE_BASE
            pose.scale(factor, factor)
            PlayerFaceExtractor.extractRenderState(graphics, skin, 0, 0, FACE_BASE)
        } finally {
            pose.popMatrix()
        }
    }

    fun extractAvatar(
        graphics: GuiGraphicsExtractor,
        skin: PlayerSkin,
        armor: List<ItemStack>,
        heldItem: ItemStack,
        showArmor: Boolean,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int,
        scale: Float,
        yawOffset: Float,
        mouseX: Float,
        mouseY: Float,
    ) {
        if (x1 <= x0 || y1 <= y0 || scale <= 0f) return
        val centerX = (x0 + x1) / 2f
        val centerY = (y0 + y1) / 2f
        val lookX = atan(((centerX - mouseX) / 48f).toDouble()).toFloat()
        val lookY = atan(((centerY - mouseY) / 48f).toDouble()).toFloat()

        val state = renderState
        state.entityType = EntityTypes.PLAYER
        state.skin = skin
        state.pose = Pose.STANDING
        state.boundingBoxWidth = 0.6f
        state.boundingBoxHeight = 1.8f
        state.eyeHeight = 1.62f
        state.scale = 1f
        state.ageScale = 1f
        state.lightCoords = LightCoordsUtil.FULL_BRIGHT
        state.isInvisible = false
        state.isInvisibleToPlayer = false
        state.isSpectator = false
        state.showHat = true
        state.showJacket = true
        state.showLeftPants = true
        state.showRightPants = true
        state.showLeftSleeve = true
        state.showRightSleeve = true
        state.showCape = true
        state.mainArm = HumanoidArm.RIGHT
        state.bodyRot = 180f + yawOffset + lookX * 16f
        state.yRot = lookX * 22f
        state.xRot = -lookY * 16f

        val helmet = if (showArmor) armor.getOrNull(0) ?: ItemStack.EMPTY else ItemStack.EMPTY
        val chest = if (showArmor) armor.getOrNull(1) ?: ItemStack.EMPTY else ItemStack.EMPTY
        val legs = if (showArmor) armor.getOrNull(2) ?: ItemStack.EMPTY else ItemStack.EMPTY
        val boots = if (showArmor) armor.getOrNull(3) ?: ItemStack.EMPTY else ItemStack.EMPTY

        if (!helmet.isEmpty && helmet.`is`(Items.PLAYER_HEAD)) {
            state.headEquipment = ItemStack.EMPTY
            state.wornHeadType = SkullBlock.Types.PLAYER
            state.wornHeadProfile = helmet.get(DataComponents.PROFILE)
        } else {
            state.headEquipment = helmet
            state.wornHeadType = null
            state.wornHeadProfile = null
        }
        state.chestEquipment = chest
        state.legsEquipment = legs
        state.feetEquipment = boots
        state.headItem.clear()

        state.rightHandItemStack = heldItem
        state.rightHandItemState.clear()
        state.rightArmPose = if (!heldItem.isEmpty) HumanoidModel.ArmPose.ITEM else HumanoidModel.ArmPose.EMPTY
        if (!heldItem.isEmpty) {
            try {
                Minecraft.getInstance().itemModelResolver.updateForTopItem(
                    state.rightHandItemState, heldItem, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND, null, null, 0,
                )
            } catch (_: RuntimeException) {
                state.rightHandItemState.clear()
            }
        }

        val cameraRotation = Quaternionf().rotateX(lookY * 14f * DEG_TO_RAD)
        val entityRotation = Quaternionf().rotateZ(Math.PI.toFloat()).mul(cameraRotation)
        val translation = Vector3f(0f, state.boundingBoxHeight / 2f + 0.04f, 0f)
        graphics.entity(state, scale, translation, entityRotation, cameraRotation, x0, y0, x1, y1)
    }

    private fun createLookup(client: Minecraft, uuidRaw: String?, name: String): Supplier<PlayerSkinRenderCache.RenderInfo>? {
        val profile = parseUuid(uuidRaw)?.let(ResolvableProfile::createUnresolved)
            ?: name.takeIf(ProfileNames::valid)?.let(ResolvableProfile::createUnresolved)
            ?: return null
        return try {
            client.playerSkinRenderCache().createLookup(profile)
        } catch (_: RuntimeException) {
            null
        }
    }

    companion object {
        private const val FACE_BASE = 32
        private const val DEG_TO_RAD = 0.017453292f

        internal fun parseUuid(raw: String?): UUID? {
            val clean = raw?.trim()?.replace("-", "") ?: return null
            if (clean.length != 32) return null
            return try {
                val formatted = "${clean.substring(0, 8)}-${clean.substring(8, 12)}-${clean.substring(12, 16)}-${clean.substring(16, 20)}-${clean.substring(20)}"
                UUID.fromString(formatted)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}
