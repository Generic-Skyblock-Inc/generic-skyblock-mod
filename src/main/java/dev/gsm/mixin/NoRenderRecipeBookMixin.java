package dev.gsm.mixin;

import dev.gsm.features.general.NoRender;
import net.minecraft.client.gui.screens.inventory.AbstractRecipeBookScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractRecipeBookScreen.class)
abstract class NoRenderRecipeBookMixin {
    @Inject(method = "initButton", at = @At("HEAD"), cancellable = true)
    private void gsm$hideRecipeBookButton(CallbackInfo callback) {
        if (NoRender.hidesRecipeBookButton()) callback.cancel();
    }
}
