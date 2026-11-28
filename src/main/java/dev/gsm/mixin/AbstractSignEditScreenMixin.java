package dev.gsm.mixin;

import dev.gsm.core.event.SignEditHooks;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractSignEditScreen.class)
abstract class AbstractSignEditScreenMixin {
    @Shadow
    @Final
    private String[] messages;

    @Inject(method = "removed()V", at = @At("HEAD"))
    private void gsm$beforeSignSubmit(CallbackInfo callback) {
        SignEditHooks.beforeSubmit(messages);
    }
}
