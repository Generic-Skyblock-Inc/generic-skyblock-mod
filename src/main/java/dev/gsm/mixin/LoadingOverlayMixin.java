package dev.gsm.mixin;

import dev.gsm.features.general.LoadingTweaks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LoadingOverlay;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LoadingOverlay.class)
abstract class LoadingOverlayMixin {
    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    private long fadeOutStart;

    @Inject(method = "isReadyToFadeOut()Z", at = @At("HEAD"), cancellable = true)
    private void gsm$skipFadeIn(CallbackInfoReturnable<Boolean> callback) {
        if (LoadingTweaks.skipsSplashFade()) callback.setReturnValue(true);
    }

    @Inject(
        method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$skipFadeOut(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo callback) {
        if (LoadingTweaks.skipsSplashFade() && fadeOutStart != -1L) {
            minecraft.gui.setOverlay(null);
            callback.cancel();
        }
    }
}
