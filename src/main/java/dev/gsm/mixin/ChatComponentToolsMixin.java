package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.gsm.features.general.ChatTools;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChatComponent.class)
abstract class ChatComponentToolsMixin {
    @ModifyVariable(
        method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/multiplayer/chat/GuiMessageSource;Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V",
        at = @At("HEAD"),
        argsOnly = true
    )
    private Component gsm$decorateMessage(Component contents) {
        return ChatTools.decorate((ChatComponentAccess) this, contents);
    }

    @Inject(
        method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/multiplayer/chat/GuiMessageSource;Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V",
        at = @At("TAIL")
    )
    private void gsm$afterMessage(
        Component contents, @Nullable MessageSignature signature, GuiMessageSource source, @Nullable GuiMessageTag tag,
        CallbackInfo callback
    ) {
        ChatTools.afterAdd((ChatComponentAccess) this);
    }

    @ModifyExpressionValue(
        method = "getHeight()I",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent;isChatFocused()Z")
    )
    private boolean gsm$peekHeight(boolean focused) {
        return focused || ChatTools.peeking();
    }
}
