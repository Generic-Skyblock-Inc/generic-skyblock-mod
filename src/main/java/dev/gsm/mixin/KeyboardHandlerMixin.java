package dev.gsm.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import dev.gsm.GsmMod;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class KeyboardHandlerMixin {
    @Shadow @Final private Minecraft minecraft;
    @Unique private final Set<InputConstants.Key> gsm$consumedKeys = new HashSet<>();

    @Inject(method = "keyPress(JILnet/minecraft/client/input/KeyEvent;)V", at = @At("HEAD"), cancellable = true)
    private void gsm$onKeyPress(long window, int action, KeyEvent key, CallbackInfo callback) {
        if (window != minecraft.getWindow().handle()) return;
        var input = InputConstants.getKey(key);
        if (action == InputConstants.PRESS) {
            gsm$consumedKeys.remove(input);
            if (GsmMod.onKeyPress(key)) {
                gsm$consumedKeys.add(input);
                callback.cancel();
            }
        } else if (action == InputConstants.REPEAT && gsm$consumedKeys.contains(input)) {
            callback.cancel();
        } else if (action == InputConstants.RELEASE) {
            gsm$consumedKeys.remove(input);
        }
    }
}
