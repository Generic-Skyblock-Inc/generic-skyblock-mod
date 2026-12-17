package dev.gsm.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.gsm.features.chat.ChatTools;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChatComponent.class)
abstract class ChatFadeMixin {
    @Inject(method = "addMessageToQueue", at = @At("HEAD"))
    private void gsm$markAdded(GuiMessage message, CallbackInfo callback) {
        ChatTools.fadeAdded(message);
    }

    @ModifyVariable(method = "forEachLine", at = @At("STORE"), ordinal = 0)
    private float gsm$fadeIn(float alpha, @Local GuiMessage.Line line) {
        return ChatTools.fadeAlpha(alpha, line.parent());
    }
}
