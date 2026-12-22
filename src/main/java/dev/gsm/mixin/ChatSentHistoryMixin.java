package dev.gsm.mixin;

import dev.gsm.features.chat.SentMessages;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChatComponent.class)
abstract class ChatSentHistoryMixin {
    @Inject(method = "addRecentChat", at = @At("TAIL"))
    private void gsm$saveSentMessage(String message, CallbackInfo callback) {
        SentMessages.sent(message);
    }

    @Inject(method = "clearMessages", at = @At("TAIL"))
    private void gsm$restoreSentMessages(boolean clearSentHistory, CallbackInfo callback) {
        if (clearSentHistory) SentMessages.restore((ChatComponent) (Object) this);
    }
}
