package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.gsm.features.render.Fullbright;
import dev.gsm.features.render.NoRender;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GameRenderer.class)
abstract class NoRenderGameRendererMixin {
    @Inject(method = "bobHurt", at = @At("HEAD"), cancellable = true)
    private void gsm$noHurtCam(CameraRenderState cameraState, PoseStack poseStack, CallbackInfo callback) {
        if (NoRender.hidesHurtCam()) callback.cancel();
    }

    @ModifyExpressionValue(method = "renderLevel", at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(FF)F", ordinal = 0))
    private float gsm$noNauseaWobble(float intensity) {
        return NoRender.hidesNausea() ? 0f : intensity;
    }

    @Inject(method = "nightVisionScale", at = @At("HEAD"), cancellable = true)
    private static void gsm$steadyNightVision(LivingEntity camera, float partialTick, CallbackInfoReturnable<Float> callback) {
        if (NoRender.hidesNightVision()) callback.setReturnValue(Fullbright.usesNightVision() ? 1f : 0f);
    }
}
