package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.gsm.features.chat.ChatRules;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ChatComponent.class)
abstract class ChatLineTintMixin {
    @WrapOperation(
        method = "lambda$extractRenderState$1(IILnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;IFLnet/minecraft/client/multiplayer/chat/GuiMessage$Line;IF)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;fill(IIIII)V")
    )
    private static void gsm$tintMentionedLine(
        ChatComponent.ChatGraphicsAccess graphics, int left, int top, int right, int bottom, int color, Operation<Void> original,
        @Local(argsOnly = true) GuiMessage.Line line, @Local(argsOnly = true, ordinal = 1) float alpha
    ) {
        original.call(graphics, left, top, right, bottom, color);
        int tint = ChatRules.lineTint(line.parent().content(), alpha);
        if (tint != 0) original.call(graphics, left, top, right, bottom, tint);
    }
}
