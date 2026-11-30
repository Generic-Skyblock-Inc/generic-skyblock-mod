package dev.gsm.mixin;

import dev.gsm.features.general.TypedCommands;
import net.minecraft.client.gui.screens.ChatScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChatScreen.class)
abstract class TypedCommandMixin {
    @Inject(method = "handleChatInput(Ljava/lang/String;Z)V", at = @At("HEAD"), cancellable = true)
    private void gsm$onTypedChat(String message, boolean addToHistory, CallbackInfo callback) {
        if (TypedCommands.intercept((ChatScreen) (Object) this, message, addToHistory)) callback.cancel();
    }
}
