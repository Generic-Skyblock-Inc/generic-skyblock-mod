package dev.gsm.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.gsm.features.general.Viewmodel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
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
//?}

//? if >=26.3 {
/*@Mixin(FirstPersonHandsAndItemsRenderer.class)
*///?} else {
@Mixin(ItemInHandRenderer.class)
//?}
abstract class ViewmodelMixin {
    //? if >=26.3 {
    /*@Inject(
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
        gsm$scale(poseStack);
    }
    *///?} else {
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
        gsm$scale(poseStack);
    }
    //?}

    @Unique
    private static void gsm$offset(InteractionHand hand, ItemStack itemStack, PoseStack poseStack) {
        if (!Viewmodel.active() || itemStack.isEmpty()) return;
        poseStack.translate(Viewmodel.offsetX(hand == InteractionHand.MAIN_HAND), Viewmodel.offsetY(), Viewmodel.offsetZ());
    }

    @Unique
    private static void gsm$scale(PoseStack poseStack) {
        if (!Viewmodel.active()) return;
        float scale = Viewmodel.scale();
        poseStack.scale(scale, scale, scale);
    }
}
