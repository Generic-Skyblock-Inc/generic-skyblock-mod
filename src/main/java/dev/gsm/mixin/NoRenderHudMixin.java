package dev.gsm.mixin;

import dev.gsm.features.general.NoRender;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Hud.class)
abstract class NoRenderHudMixin {
    @Inject(method = "extractEffects", at = @At("HEAD"), cancellable = true)
    private void gsm$hideEffects(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo callback) {
        if (NoRender.hidesStatusEffects()) callback.cancel();
    }

    @Inject(method = "extractConfusionOverlay", at = @At("HEAD"), cancellable = true)
    private void gsm$hideNauseaOverlay(GuiGraphicsExtractor graphics, float strength, CallbackInfo callback) {
        if (NoRender.hidesNausea()) callback.cancel();
    }
}
