package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.gsm.features.render.Viewmodel;
import dev.gsm.features.render.ViewmodelPreview;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//? if >=26.3 {
/*import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
*///?} else {
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import org.joml.Quaternionfc;
//?}

//? if >=26.3 {
/*@Mixin(FirstPersonHandsAndItemsRenderer.class)
*///?} else {
@Mixin(ItemInHandRenderer.class)
//?}
abstract class ViewmodelMixin {
    @Unique
    private boolean gsm$scaledAtSwing;

    //? if >=26.3 {
    /*@WrapOperation(
        method = "submitHandsWithItems",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/FirstPersonHandsAndItemsRenderer;submitArmWithItem(Lnet/minecraft/client/renderer/state/level/PlayerRenderState;Lnet/minecraft/client/renderer/state/level/FirstPersonHandsAndItemsRenderState;FFLnet/minecraft/world/InteractionHand;FLnet/minecraft/world/item/ItemStack;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V",
            ordinal = 0
        )
    )
    private void gsm$previewHand(
        FirstPersonHandsAndItemsRenderer renderer, PlayerRenderState playerState, FirstPersonHandsAndItemsRenderState state,
        float partialTicks, float xRot, InteractionHand hand, float attack, ItemStack itemStack, float inverseArmHeight,
        PoseStack poseStack, SubmitNodeCollector submitNodeCollector, int lightCoords, Operation<Void> original
    ) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || !ViewmodelPreview.showing()) {
            original.call(renderer, playerState, state, partialTicks, xRot, hand, attack, itemStack, inverseArmHeight, poseStack, submitNodeCollector, lightCoords);
            return;
        }
        ItemStack shown = ViewmodelPreview.stack(itemStack);
        playerState.avatarRenderState.currentSwing = new LivingEntity.SwingDescription(hand, shown.getAttackAnimation(), ViewmodelPreview.VANILLA_SWING_TICKS);
        if (shown != itemStack) {
            ItemDisplayContext context = gsm$isRightArm(playerState.avatarRenderState.mainArm, hand)
                ? ItemDisplayContext.FIRST_PERSON_RIGHT_HAND : ItemDisplayContext.FIRST_PERSON_LEFT_HAND;
            Minecraft.getInstance().getItemModelResolver().updateForLiving(state.mainHandRenderState, shown, context, player);
        }
        ViewmodelPreview.submitHand(() -> original.call(
            renderer, playerState, state, partialTicks, xRot, hand, ViewmodelPreview.attack(), shown, 0f, poseStack, submitNodeCollector, lightCoords
        ));
    }

    @WrapOperation(
        method = "submitHandsWithItems",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;rotateDegrees(Lcom/mojang/math/Axis;F)V")
    )
    private void gsm$noHandSway(PoseStack poseStack, Axis axis, float degrees, Operation<Void> original) {
        if (!Viewmodel.disablesHandSway()) original.call(poseStack, axis, degrees);
    }

    @Inject(
        method = "submitArmWithItem",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;pushPose()V", ordinal = 0, shift = At.Shift.AFTER)
    )
    private void gsm$offsetItem(
        PlayerRenderState playerState, FirstPersonHandsAndItemsRenderState state, float partialTicks, float xRot,
        InteractionHand hand, float attack, ItemStack itemStack, float inverseArmHeight, PoseStack poseStack,
        SubmitNodeCollector submitNodeCollector, int lightCoords, CallbackInfo callback
    ) {
        gsm$offset(gsm$isRightArm(playerState.avatarRenderState.mainArm, hand), itemStack, poseStack);
    }

    @Inject(
        method = "submitArmWithItem",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState;submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;III)V"
        )
    )
    private void gsm$scaleItem(
        PlayerRenderState playerState, FirstPersonHandsAndItemsRenderState state, float partialTicks, float xRot,
        InteractionHand hand, float attack, ItemStack itemStack, float inverseArmHeight, PoseStack poseStack,
        SubmitNodeCollector submitNodeCollector, int lightCoords, CallbackInfo callback
    ) {
        gsm$transformItem(gsm$isRightArm(playerState.avatarRenderState.mainArm, hand), hand, itemStack, poseStack);
    }

    @Inject(method = "renderPlayerArm", at = @At("HEAD"))
    private void gsm$offsetFist(
        PoseStack poseStack, SubmitNodeCollector submitNodeCollector, int lightCoords, float inverseArmHeight,
        float attackValue, HumanoidArm arm, PlayerRenderState playerState, CallbackInfo callback
    ) {
        gsm$offsetFist(arm, poseStack);
    }

    @Inject(
        method = "renderPlayerArm",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/FirstPersonHandsAndItemsRenderer;renderPlayerHand(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/world/entity/HumanoidArm;Lnet/minecraft/client/renderer/state/level/PlayerRenderState;)V"
        )
    )
    private void gsm$scaleFist(
        PoseStack poseStack, SubmitNodeCollector submitNodeCollector, int lightCoords, float inverseArmHeight,
        float attackValue, HumanoidArm arm, PlayerRenderState playerState, CallbackInfo callback
    ) {
        gsm$scaleFist(poseStack);
    }
    *///?} else {
    @WrapOperation(
        method = "submitHandsWithItems",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;submitArmWithItem(Lnet/minecraft/client/player/AbstractClientPlayer;FFLnet/minecraft/world/InteractionHand;FLnet/minecraft/world/item/ItemStack;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V",
            ordinal = 0
        )
    )
    private void gsm$previewHand(
        ItemInHandRenderer renderer, AbstractClientPlayer player, float frameInterp, float xRot, InteractionHand hand, float attack,
        ItemStack itemStack, float inverseArmHeight, PoseStack poseStack, SubmitNodeCollector submitNodeCollector, int lightCoords,
        Operation<Void> original
    ) {
        if (!ViewmodelPreview.showing()) {
            original.call(renderer, player, frameInterp, xRot, hand, attack, itemStack, inverseArmHeight, poseStack, submitNodeCollector, lightCoords);
            return;
        }
        ViewmodelPreview.submitHand(() -> original.call(
            renderer, player, frameInterp, xRot, hand, ViewmodelPreview.attack(), ViewmodelPreview.stack(itemStack), 0f, poseStack, submitNodeCollector, lightCoords
        ));
    }

    @WrapOperation(
        method = "submitHandsWithItems",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;mulPose(Lorg/joml/Quaternionfc;)V")
    )
    private void gsm$noHandSway(PoseStack poseStack, Quaternionfc quaternion, Operation<Void> original) {
        if (!Viewmodel.disablesHandSway()) original.call(poseStack, quaternion);
    }

    @Inject(
        method = "submitArmWithItem",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;pushPose()V", ordinal = 0, shift = At.Shift.AFTER)
    )
    private void gsm$offsetItem(
        AbstractClientPlayer player, float frameInterp, float xRot, InteractionHand hand, float attack, ItemStack itemStack,
        float inverseArmHeight, PoseStack poseStack, SubmitNodeCollector submitNodeCollector, int lightCoords,
        CallbackInfo callback
    ) {
        gsm$offset(gsm$isRightArm(player.getMainArm(), hand), itemStack, poseStack);
    }

    @Inject(
        method = "submitArmWithItem",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ItemInHandRenderer;renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V"
        )
    )
    private void gsm$scaleItem(
        AbstractClientPlayer player, float frameInterp, float xRot, InteractionHand hand, float attack, ItemStack itemStack,
        float inverseArmHeight, PoseStack poseStack, SubmitNodeCollector submitNodeCollector, int lightCoords,
        CallbackInfo callback
    ) {
        gsm$transformItem(gsm$isRightArm(player.getMainArm(), hand), hand, itemStack, poseStack);
    }

    @Inject(method = "renderPlayerArm", at = @At("HEAD"))
    private void gsm$offsetFist(
        PoseStack poseStack, SubmitNodeCollector submitNodeCollector, int lightCoords, float inverseArmHeight,
        float attackValue, HumanoidArm arm, CallbackInfo callback
    ) {
        gsm$offsetFist(arm, poseStack);
    }

    @Inject(
        method = "renderPlayerArm",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/player/AbstractClientPlayer;getSkin()Lnet/minecraft/world/entity/player/PlayerSkin;"
        )
    )
    private void gsm$scaleFist(
        PoseStack poseStack, SubmitNodeCollector submitNodeCollector, int lightCoords, float inverseArmHeight,
        float attackValue, HumanoidArm arm, CallbackInfo callback
    ) {
        gsm$scaleFist(poseStack);
    }
    //?}

    @Inject(method = "swingArm", at = @At("HEAD"))
    private void gsm$scaleAtSwing(float attack, PoseStack poseStack, int invert, HumanoidArm arm, CallbackInfo callback) {
        if (!Viewmodel.active()) return;
        float scale = Viewmodel.scale();
        if (scale != 1f) poseStack.scale(scale, scale, scale);
        gsm$scaledAtSwing = true;
    }

    @WrapOperation(
        method = "swingArm",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(FFF)V", ordinal = 0)
    )
    private void gsm$scaleSwing(PoseStack poseStack, float x, float y, float z, Operation<Void> original) {
        if (!Viewmodel.active()) {
            original.call(poseStack, x, y, z);
            return;
        }
        original.call(poseStack, x * Viewmodel.swingX(), y * Viewmodel.swingY(), z * Viewmodel.swingZ());
    }

    @Unique
    private static boolean gsm$isRightArm(HumanoidArm mainArm, InteractionHand hand) {
        HumanoidArm arm = hand == InteractionHand.MAIN_HAND ? mainArm : mainArm.getOpposite();
        return arm == HumanoidArm.RIGHT;
    }

    @Unique
    private void gsm$offset(boolean rightArm, ItemStack itemStack, PoseStack poseStack) {
        gsm$scaledAtSwing = false;
        if (!Viewmodel.active() || itemStack.isEmpty()) return;
        poseStack.translate(Viewmodel.offsetX(rightArm), Viewmodel.offsetY(), Viewmodel.offsetZ());
    }

    @Unique
    private static void gsm$offsetFist(HumanoidArm arm, PoseStack poseStack) {
        if (!Viewmodel.appliesToFist()) return;
        poseStack.translate(Viewmodel.offsetX(arm == HumanoidArm.RIGHT), Viewmodel.offsetY(), Viewmodel.offsetZ());
    }

    @Unique
    private static void gsm$scaleFist(PoseStack poseStack) {
        if (!Viewmodel.appliesToFist()) return;
        float scale = Viewmodel.scale();
        if (scale != 1f) poseStack.scale(scale, scale, scale);
    }

    @Unique
    private void gsm$transformItem(boolean rightArm, InteractionHand hand, ItemStack itemStack, PoseStack poseStack) {
        if (!Viewmodel.active() || itemStack.isEmpty()) return;
        float sign = rightArm ? 1f : -1f;
        if (Viewmodel.isSwordBlocking(hand, itemStack)) {
            poseStack.translate(sign * -0.14142136f, 0.08f, 0.14142136f);
            gsm$rotate(poseStack, Axis.XP, -102.25f);
            gsm$rotate(poseStack, Axis.YP, sign * 13.365f);
            gsm$rotate(poseStack, Axis.ZP, sign * 78.05f);
        } else if (Viewmodel.usesOldBow() && itemStack.is(Items.BOW)) {
            poseStack.translate(sign * 0.02f, -0.05f, 0.06f);
            gsm$rotate(poseStack, Axis.YP, sign * -10f);
            gsm$rotate(poseStack, Axis.XP, 8f);
        } else if (Viewmodel.usesOldRod() && itemStack.is(Items.FISHING_ROD)) {
            poseStack.translate(sign * 0.06f, 0.04f, -0.05f);
            gsm$rotate(poseStack, Axis.YP, sign * 15f);
            gsm$rotate(poseStack, Axis.XP, -10f);
        }
        float rx = Viewmodel.rotateX();
        float ry = Viewmodel.rotateY(rightArm);
        float rz = Viewmodel.rotateZ(rightArm);
        if (rx != 0f) gsm$rotate(poseStack, Axis.XP, rx);
        if (ry != 0f) gsm$rotate(poseStack, Axis.YP, ry);
        if (rz != 0f) gsm$rotate(poseStack, Axis.ZP, rz);
        if (gsm$scaledAtSwing) return;
        float scale = Viewmodel.scale();
        if (scale != 1f) poseStack.scale(scale, scale, scale);
    }

    @Unique
    private static void gsm$rotate(PoseStack poseStack, Axis axis, float degrees) {
        //? if >=26.3 {
        /*poseStack.rotateDegrees(axis, degrees);
        *///?} else {
        poseStack.mulPose(axis.rotationDegrees(degrees));
        //?}
    }
}
