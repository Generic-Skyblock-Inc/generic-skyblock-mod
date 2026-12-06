package dev.gsm.mixin;

import dev.gsm.features.general.ChatScroll;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
abstract class ChatPeekScrollMixin {
    @Inject(
        method = "onScroll(JDD)V",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/FramerateLimitTracker;onInputReceived()V",
            shift = At.Shift.AFTER
        ),
        cancellable = true
    )
    private void gsm$peekScroll(long window, double horizontal, double vertical, CallbackInfo callback) {
        if (ChatScroll.consumePeekScroll(vertical)) callback.cancel();
    }
}
