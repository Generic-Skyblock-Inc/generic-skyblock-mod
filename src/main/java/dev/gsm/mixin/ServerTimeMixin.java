package dev.gsm.mixin;

import dev.gsm.features.hud.SystemInfoHud;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
abstract class ServerTimeMixin {
    @Inject(method = "handleSetTime(Lnet/minecraft/network/protocol/game/ClientboundSetTimePacket;)V", at = @At("RETURN"))
    private void gsm$onServerTime(ClientboundSetTimePacket packet, CallbackInfo callback) {
        SystemInfoHud.onTimePacket(packet.gameTime());
    }
}
