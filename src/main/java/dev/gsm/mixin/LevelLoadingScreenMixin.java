package dev.gsm.mixin;

import dev.gsm.features.general.LoadingTweaks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelLoadingScreen.class)
abstract class LevelLoadingScreenMixin {
    @Shadow
    private LevelLoadingScreen.Reason reason;

    @Inject(
        method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$skipLoadingScreen(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo callback) {
        if (LoadingTweaks.skipsWorldLoading() && reason == LevelLoadingScreen.Reason.OTHER && Minecraft.getInstance().level != null) {
            callback.cancel();
        }
    }

    @Inject(
        method = "extractBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$skipLoadingBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo callback) {
        if (LoadingTweaks.skipsWorldLoading() && reason == LevelLoadingScreen.Reason.OTHER && Minecraft.getInstance().level != null) {
            callback.cancel();
        }
    }
}
