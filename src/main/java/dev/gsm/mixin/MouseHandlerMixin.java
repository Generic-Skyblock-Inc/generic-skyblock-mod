package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.gsm.GsmMod;
import dev.gsm.features.farming.FarmingMouseLock;
import dev.gsm.util.InputUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
abstract class MouseHandlerMixin {
    @Shadow @Final private Minecraft minecraft;

    @ModifyExpressionValue(
        method = "turnPlayer(D)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/OptionInstance;get()Ljava/lang/Object;", ordinal = 0)
    )
    private Object gsm$farmingSensitivity(Object original) {
        return FarmingMouseLock.sensitivity((Double) original);
    }

    @Inject(method = "onButton(JLnet/minecraft/client/input/MouseButtonInfo;I)V", at = @At("HEAD"), cancellable = true)
    private void gsm$pressBoundButton(long window, MouseButtonInfo info, int action, CallbackInfo callback) {
        if (window != minecraft.getWindow().handle() || minecraft.gui.overlay() != null) return;
        KeyEvent key = InputUtil.mouseKey(info);
        if (key != null && GsmMod.keyClaims.cancelsMouse(action, key, minecraft.gui.screen())) callback.cancel();
    }
}
