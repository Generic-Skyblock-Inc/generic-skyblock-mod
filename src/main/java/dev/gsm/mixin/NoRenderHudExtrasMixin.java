package dev.gsm.mixin;

import dev.gsm.features.general.NoRender;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Hud.class)
abstract class NoRenderHudExtrasMixin {
    @Inject(method = "extractSelectedItemName", at = @At("HEAD"), cancellable = true)
    private void gsm$hideHeldItemName(GuiGraphicsExtractor graphics, CallbackInfo callback) {
        if (NoRender.hidesHeldItemName()) callback.cancel();
    }
}
