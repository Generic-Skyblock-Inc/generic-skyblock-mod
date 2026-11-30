package dev.gsm.mixin;

import dev.gsm.features.general.StatusHud;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
abstract class ClickRateMixin {
    @Inject(method = "onButton", at = @At("HEAD"))
    private void gsm$countClick(long window, MouseButtonInfo info, int action, CallbackInfo callback) {
        StatusHud.onMouseButton(info.button(), action);
    }
}
