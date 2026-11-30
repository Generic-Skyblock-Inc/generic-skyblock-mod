package dev.gsm.mixin;

import dev.gsm.features.general.NoRender;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ToastManager.class)
abstract class ToastFilterMixin {
    @Inject(method = "addToast", at = @At("HEAD"), cancellable = true)
    private void gsm$filterToast(Toast toast, CallbackInfo callback) {
        if (NoRender.hidesToast(toast)) callback.cancel();
    }
}
