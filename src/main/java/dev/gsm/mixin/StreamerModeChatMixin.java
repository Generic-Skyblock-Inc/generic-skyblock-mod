package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.gsm.features.chat.ChatRules;
import dev.gsm.features.general.StreamerMode;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GuiMessage.class)
abstract class StreamerModeChatMixin {
    @ModifyExpressionValue(
        method = "splitLines",
        at = @At(value = "FIELD", target = "Lnet/minecraft/client/multiplayer/chat/GuiMessage;content:Lnet/minecraft/network/chat/Component;", opcode = Opcodes.GETFIELD)
    )
    private Component gsm$replaceBeforeWrapping(Component content) {
        return ChatRules.replacedLine(StreamerMode.chatLine(content));
    }
}
