package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.gsm.features.general.Viewmodel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
//? if >=26.3 {
/*import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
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
    //? if >=26.3 {
    /*@WrapOperation(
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
        gsm$offset(hand, itemStack, poseStack);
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
        gsm$transformItem(hand, itemStack, poseStack);
    }
    *///?} else {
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
        gsm$offset(hand, itemStack, poseStack);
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
        gsm$transformItem(hand, itemStack, poseStack);
    }
    //?}

    @Unique
    private static void gsm$offset(InteractionHand hand, ItemStack itemStack, PoseStack poseStack) {
        if (!Viewmodel.active() || itemStack.isEmpty()) return;
        boolean mainHand = hand == InteractionHand.MAIN_HAND;
        poseStack.translate(Viewmodel.offsetX(mainHand), Viewmodel.offsetY(), Viewmodel.offsetZ());
    }

    @Unique
    private static void gsm$transformItem(InteractionHand hand, ItemStack itemStack, PoseStack poseStack) {
        if (!Viewmodel.active() || itemStack.isEmpty()) return;
        boolean mainHand = hand == InteractionHand.MAIN_HAND;
        float sign = mainHand ? 1f : -1f;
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
        float ry = Viewmodel.rotateY(mainHand);
        float rz = Viewmodel.rotateZ(mainHand);
        if (rx != 0f) gsm$rotate(poseStack, Axis.XP, rx);
        if (ry != 0f) gsm$rotate(poseStack, Axis.YP, ry);
        if (rz != 0f) gsm$rotate(poseStack, Axis.ZP, rz);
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
