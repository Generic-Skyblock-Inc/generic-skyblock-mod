package dev.gsm.mixin;

import dev.gsm.features.general.NoRender;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.EffectsInInventory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EffectsInInventory.class)
abstract class NoRenderInventoryEffectsMixin {
    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void gsm$hideInventoryEffects(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo callback) {
        if (NoRender.hidesInventoryEffects()) callback.cancel();
    }
}
