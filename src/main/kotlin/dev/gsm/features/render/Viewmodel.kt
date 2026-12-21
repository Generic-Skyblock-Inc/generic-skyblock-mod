package dev.gsm.features.render

import dev.gsm.core.feature.Category
import dev.gsm.core.feature.Feature
import dev.gsm.core.feature.GsmFeature
import net.minecraft.client.Minecraft
import net.minecraft.tags.ItemTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.item.ItemStack

@GsmFeature
internal object Viewmodel : Feature("viewmodel", "Viewmodel", "moves, scales and animates your held item", Category.RENDER) {
    private val offsetX = group("Transform") { slider("offset_x", "Offset X", 0.0, -1.0..1.0) }
    private val offsetY = group("Transform") { slider("offset_y", "Offset Y", 0.0, -1.0..1.0) }
    private val offsetZ = group("Transform") { slider("offset_z", "Offset Z", 0.0, -1.0..1.0) }
    private val rotateX = group("Transform") { slider("rotate_x", "Rotate X", 0.0, -180.0..180.0) }
    private val rotateY = group("Transform") { slider("rotate_y", "Rotate Y", 0.0, -180.0..180.0) }
    private val rotateZ = group("Transform") { slider("rotate_z", "Rotate Z", 0.0, -180.0..180.0) }
    private val itemScale = group("Transform") { slider("scale", "Scale", 1.0, 0.1..2.0) }
    private val applyToFist = group("Transform") { toggle("apply_to_fist", "Apply to Fist").describedAs("moves and scales your empty hand too") }
    private val swingSpeed = group("Animations") {
        stepper("swing_speed", "Swing Speed", 1.0, 0.25..2.5, 0.05) { "${Math.round(it * 100)}%" }
    }
    private val ignoreHaste = group("Animations") { toggle("ignore_haste", "Ignore Haste on Swing") }
    private val ignoreMiningFatigue = group("Animations") { toggle("ignore_mining_fatigue", "Ignore Mining Fatigue") }
    private val swingX = group("Animations") { slider("swing_x", "Swing X", 1.0, 0.0..2.0) }
    private val swingY = group("Animations") { slider("swing_y", "Swing Y", 1.0, 0.0..2.0) }
    private val swingZ = group("Animations") { slider("swing_z", "Swing Z", 1.0, 0.0..2.0) }
    private val noHandSway = group("Animations") { toggle("no_hand_sway", "No Hand Sway") }
    private val swordBlock = group("Old Animations") {
        toggle("sword_block", "1.8 Sword Block").describedAs("hold use with a sword, visual only")
    }
    private val stopBreakingWhileBlocking = group("Old Animations") {
        toggle("stop_breaking_while_blocking", "Stop Breaking While Blocking", true, visibleWhen = { swordBlock.value })
    }
    private val fastCrouch = group("Old Animations") {
        toggle("fast_crouch", "Fast Crouch").describedAs("client side camera eye height snap only")
    }
    private val oldBowPosition = group("Old Animations") { toggle("old_bow_position", "Old Bow Position") }
    private val oldRodPosition = group("Old Animations") { toggle("old_rod_position", "Old Fishing Rod Position") }

    const val SWORD_BLOCK_ARM_PITCH = -0.7853982f
    const val SWORD_BLOCK_ARM_YAW = 0.5235988f

    @JvmStatic
    fun active(): Boolean = enabled

    @JvmStatic
    fun offsetX(rightArm: Boolean): Float = offsetX.value.toFloat() * if (rightArm) 1f else -1f

    @JvmStatic
    fun offsetY(): Float = offsetY.value.toFloat()

    @JvmStatic
    fun offsetZ(): Float = offsetZ.value.toFloat()

    @JvmStatic
    fun rotateX(): Float = rotateX.value.toFloat()

    @JvmStatic
    fun rotateY(rightArm: Boolean): Float = rotateY.value.toFloat() * if (rightArm) 1f else -1f

    @JvmStatic
    fun rotateZ(rightArm: Boolean): Float = rotateZ.value.toFloat() * if (rightArm) 1f else -1f

    @JvmStatic
    fun scale(): Float = itemScale.value.toFloat()

    @JvmStatic
    fun appliesToFist(): Boolean = enabled && applyToFist.value

    @JvmStatic
    fun swingX(): Float = swingX.value.toFloat()

    @JvmStatic
    fun swingY(): Float = swingY.value.toFloat()

    @JvmStatic
    fun swingZ(): Float = swingZ.value.toFloat()

    @JvmStatic
    fun disablesHandSway(): Boolean = enabled && noHandSway.value

    private var ownPoseEyeHeight: Float? = null

    @JvmStatic
    fun recordOwnPose(player: Player) {
        if (player === Minecraft.getInstance().player) ownPoseEyeHeight = player.eyeHeight
    }

    @JvmStatic
    fun fastCrouchEyeHeight(entity: Entity?): Float? {
        if (!enabled || !fastCrouch.value) return null
        val player = Minecraft.getInstance().player ?: return null
        if (entity !== player) return null
        return ownPoseEyeHeight ?: player.eyeHeight
    }

    @JvmStatic
    fun usesOldBow(): Boolean = enabled && oldBowPosition.value

    @JvmStatic
    fun usesOldRod(): Boolean = enabled && oldRodPosition.value

    private var previewBlocking: Boolean? = null

    fun canSwordBlock(stack: ItemStack): Boolean = enabled && swordBlock.value && stack.`is`(ItemTags.SWORDS)

    fun drawPreview(blocking: Boolean, draw: () -> Unit) {
        previewBlocking = blocking
        try {
            draw()
        } finally {
            previewBlocking = null
        }
    }

    @JvmStatic
    fun isSwordBlocking(hand: InteractionHand, stack: ItemStack): Boolean {
        if (hand != InteractionHand.MAIN_HAND || !canSwordBlock(stack)) return false
        previewBlocking?.let { return it }
        val client: Minecraft? = Minecraft.getInstance()
        val player = client?.player ?: return false
        return client.gui.screen() == null && client.options.keyUse.isDown && !player.isUsingItem
    }

    @JvmStatic
    fun blocksMiningWhileSwordBlocking(): Boolean {
        if (!enabled || !swordBlock.value || !stopBreakingWhileBlocking.value) return false
        val client: Minecraft? = Minecraft.getInstance()
        val player = client?.player ?: return false
        return isSwordBlocking(InteractionHand.MAIN_HAND, player.mainHandItem)
    }

    @JvmStatic
    fun swingDuration(vanillaDuration: Int): Int {
        if (!enabled) return vanillaDuration
        val base = ViewmodelLogic.baseSwingDuration(vanillaDuration, ignoreHaste.value, ignoreMiningFatigue.value)
        return ViewmodelLogic.swingDuration(base, swingSpeed.value)
    }
}

internal object ViewmodelLogic {
    private const val NORMAL_SWING_TICKS = 6

    fun baseSwingDuration(vanillaDuration: Int, ignoreHaste: Boolean, ignoreMiningFatigue: Boolean): Int {
        var base = vanillaDuration
        if (ignoreHaste && base < NORMAL_SWING_TICKS) base = NORMAL_SWING_TICKS
        if (ignoreMiningFatigue && base > NORMAL_SWING_TICKS) base = NORMAL_SWING_TICKS
        return base
    }

    fun swingDuration(baseTicks: Int, speedMultiplier: Double): Int {
        val safeSpeed = speedMultiplier.coerceIn(0.25, 2.5)
        return Math.round(baseTicks / safeSpeed).toInt().coerceAtLeast(1)
    }

    fun previewSwing(millis: Long, swingTicks: Int): Float {
        val swingMillis = swingTicks * 50L
        val elapsed = Math.floorMod(millis, swingMillis + PREVIEW_SWING_PAUSE_MILLIS)
        return if (elapsed < swingMillis) elapsed / swingMillis.toFloat() else 0f
    }

    fun previewCrop(pictureAspect: Float, screenAspect: Float): Float = (screenAspect / pictureAspect).coerceAtMost(1f)

    private const val PREVIEW_SWING_PAUSE_MILLIS = 450L
}
