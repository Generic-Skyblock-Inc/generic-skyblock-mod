package dev.gsm.mixin;

import dev.gsm.features.render.SmoothTeleport;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
abstract class ClientPacketListenerMixin {
    @Inject(method = "handleMovePlayer(Lnet/minecraft/network/protocol/game/ClientboundPlayerPositionPacket;)V", at = @At("HEAD"))
    private void gsm$beforeServerTeleport(ClientboundPlayerPositionPacket packet, CallbackInfo callback) {
        SmoothTeleport.beforeServerTeleport();
    }

    @Inject(method = "handleMovePlayer(Lnet/minecraft/network/protocol/game/ClientboundPlayerPositionPacket;)V", at = @At("RETURN"))
    private void gsm$afterServerTeleport(ClientboundPlayerPositionPacket packet, CallbackInfo callback) {
        SmoothTeleport.afterServerTeleport();
    }
}
