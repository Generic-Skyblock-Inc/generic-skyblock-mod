package dev.gsm.mixin;

import dev.gsm.features.general.ChatTools;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(Hud.class)
abstract class ChatPeekHudMixin {
    @ModifyArg(
        method = "extractChat",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/components/ChatComponent;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;IIILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;Z)V"
        ),
        index = 5
    )
    private ChatComponent.DisplayMode gsm$peekChat(ChatComponent.DisplayMode mode) {
        return ChatTools.peeking() ? ChatComponent.DisplayMode.FOREGROUND : mode;
    }
}
