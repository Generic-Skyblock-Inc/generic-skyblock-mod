package dev.gsm.mixin;

import dev.gsm.features.general.ChatTools;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
abstract class CommandConfirmSkipMixin {
    @Inject(method = "openCommandSendConfirmationWindow", at = @At("HEAD"), cancellable = true)
    private void gsm$skipConfirmation(String command, String messageKey, Screen screenAfterCommand, CallbackInfo callback) {
        if (!ChatTools.skipsCommandConfirmation()) return;
        ((ClientPacketListener) (Object) this).send(new ServerboundChatCommandPacket(command));
        Minecraft.getInstance().gui.setScreen(screenAfterCommand);
        callback.cancel();
    }
}
