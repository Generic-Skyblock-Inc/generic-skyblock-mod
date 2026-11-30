package dev.gsm.mixin;

import dev.gsm.GsmMod;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class KeyboardHandlerMixin {
    @Shadow @Final private Minecraft minecraft;

    @Inject(method = "keyPress(JILnet/minecraft/client/input/KeyEvent;)V", at = @At("HEAD"), cancellable = true)
    private void gsm$onKeyPress(long window, int action, KeyEvent key, CallbackInfo callback) {
        if (window != minecraft.getWindow().handle()) return;
        if (GsmMod.keyClaims.cancelsKey(action, key)) callback.cancel();
    }

    @Inject(method = "charTyped(JLnet/minecraft/client/input/CharacterEvent;)V", at = @At("HEAD"), cancellable = true)
    private void gsm$onCharTyped(long window, CharacterEvent event, CallbackInfo callback) {
        if (window == minecraft.getWindow().handle() && GsmMod.keyClaims.cancelsChar()) callback.cancel();
    }
}
