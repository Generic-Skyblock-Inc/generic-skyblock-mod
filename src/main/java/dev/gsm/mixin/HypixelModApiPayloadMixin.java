package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.gsm.core.hypixel.HypixelModApi;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin({ClientboundCustomPayloadPacket.class, ServerboundCustomPayloadPacket.class})
abstract class HypixelModApiPayloadMixin {
    @ModifyExpressionValue(
        method = "<clinit>",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;codec(Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload$FallbackProvider;Ljava/util/List;)Lnet/minecraft/network/codec/StreamCodec;"
        )
    )
    private static StreamCodec<FriendlyByteBuf, CustomPacketPayload> gsm$hypixelModApi(StreamCodec<FriendlyByteBuf, CustomPacketPayload> codec) {
        return HypixelModApi.wrap(codec);
    }
}
