package dev.gsm.mixin;

import dev.gsm.features.general.SystemInfoHud;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
abstract class ClickRateMixin {
    @Inject(
        method = "onButton(JLnet/minecraft/client/input/MouseButtonInfo;I)V",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/FramerateLimitTracker;onInputReceived()V",
            shift = At.Shift.AFTER
        )
    )
    private void gsm$countClick(long window, MouseButtonInfo info, int action, CallbackInfo callback) {
        SystemInfoHud.onMouseButton(info.button(), action);
    }
}
