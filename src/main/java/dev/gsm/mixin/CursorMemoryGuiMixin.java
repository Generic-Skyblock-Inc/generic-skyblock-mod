package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.gsm.features.inventory.InputTweaks;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
abstract class CursorMemoryGuiMixin {
    @Shadow public abstract Screen screen();

    @Inject(method = "setScreen", at = @At("HEAD"))
    private void gsm$rememberOutgoingScreen(Screen screen, CallbackInfo ci, @Share("outgoing") LocalRef<Screen> outgoing) {
        outgoing.set(screen());
    }

    @WrapOperation(
        method = "setScreen",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/MouseHandler;grabMouse()V")
    )
    private void gsm$rememberContainerCursor(MouseHandler mouse, Operation<Void> original, @Share("outgoing") LocalRef<Screen> outgoing) {
        InputTweaks.onScreenChangeStart(outgoing.get());
        try {
            original.call(mouse);
        } finally {
            InputTweaks.onScreenChangeEnd();
        }
    }
}
