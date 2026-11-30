package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.gsm.features.general.ChatTools;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Hud.class)
abstract class ChatKeepOnDisconnectMixin {
    @WrapOperation(
        method = "onDisconnected",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent;clearMessages(Z)V")
    )
    private void gsm$keepChat(ChatComponent chat, boolean clearSentHistory, Operation<Void> original) {
        if (!ChatTools.keepsChatOnDisconnect()) original.call(chat, clearSentHistory);
    }
}
