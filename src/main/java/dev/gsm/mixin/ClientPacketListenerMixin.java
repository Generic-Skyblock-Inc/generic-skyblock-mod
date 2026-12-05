package dev.gsm.mixin;

import dev.gsm.core.event.PacketEvents;
import dev.gsm.features.render.SmoothTeleport;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.ping.ClientboundPongResponsePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
abstract class ClientPacketListenerMixin {
    @Shadow
    private ClientLevel level;

    @Inject(
        method = "handleMovePlayer(Lnet/minecraft/network/protocol/game/ClientboundPlayerPositionPacket;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V",
            shift = At.Shift.AFTER
        )
    )
    private void gsm$beforeServerTeleport(ClientboundPlayerPositionPacket packet, CallbackInfo callback) {
        SmoothTeleport.beforeServerTeleport();
        PacketEvents.onServerTeleport(packet);
    }

    @Inject(method = "handleMovePlayer(Lnet/minecraft/network/protocol/game/ClientboundPlayerPositionPacket;)V", at = @At("RETURN"))
    private void gsm$afterServerTeleport(ClientboundPlayerPositionPacket packet, CallbackInfo callback) {
        SmoothTeleport.afterServerTeleport();
    }

    @Inject(
        method = "handleSoundEvent(Lnet/minecraft/network/protocol/game/ClientboundSoundPacket;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V",
            shift = At.Shift.AFTER
        )
    )
    private void gsm$onSoundPacket(ClientboundSoundPacket packet, CallbackInfo callback) {
        PacketEvents.onSoundPacket(packet);
    }

    @Inject(
        method = "handleBlockUpdate(Lnet/minecraft/network/protocol/game/ClientboundBlockUpdatePacket;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V",
            shift = At.Shift.AFTER
        )
    )
    private void gsm$onBlockUpdate(ClientboundBlockUpdatePacket packet, CallbackInfo callback) {
        PacketEvents.onBlockUpdate(this.level, packet.getPos(), packet.getBlockState());
    }

    @Inject(
        method = "handleChunkBlocksUpdate(Lnet/minecraft/network/protocol/game/ClientboundSectionBlocksUpdatePacket;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V",
            shift = At.Shift.AFTER
        )
    )
    private void gsm$onChunkBlocksUpdate(ClientboundSectionBlocksUpdatePacket packet, CallbackInfo callback) {
        if (!PacketEvents.hasBlockUpdateSubscribers()) return;
        ClientLevel currentLevel = this.level;
        packet.runUpdates((pos, state) -> PacketEvents.onBlockUpdate(currentLevel, pos, state));
    }

    @Inject(method = "handlePongResponse(Lnet/minecraft/network/protocol/ping/ClientboundPongResponsePacket;)V", at = @At("HEAD"))
    private void gsm$onPongResponse(ClientboundPongResponsePacket packet, CallbackInfo callback) {
        PacketEvents.onPongResponse(packet.time());
    }
}
