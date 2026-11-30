package dev.gsm.mixin;

import dev.gsm.features.general.NoRender;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ScreenEffectRenderer.class)
abstract class NoRenderScreenOverlayExtrasMixin {
    @Inject(method = "submitWater", at = @At("HEAD"), cancellable = true)
    private static void gsm$waterOverlay(CallbackInfo callback) {
        if (NoRender.hidesWaterOverlay()) callback.cancel();
    }

    @Inject(method = "submitBlockSprite", at = @At("HEAD"), cancellable = true)
    private static void gsm$inWallOverlay(CallbackInfo callback) {
        if (NoRender.hidesInWallOverlay()) callback.cancel();
    }
}
