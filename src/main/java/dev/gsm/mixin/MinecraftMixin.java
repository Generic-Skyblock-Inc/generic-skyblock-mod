package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.gsm.features.inventory.SlotLock;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

@Mixin(Minecraft.class)
abstract class MinecraftMixin {
    @Shadow @Nullable public LocalPlayer player;

    @WrapOperation(
        method = "handleKeybinds()V",
        slice = @Slice(from = @At(value = "FIELD", target = "Lnet/minecraft/client/Options;keyDrop:Lnet/minecraft/client/KeyMapping;")),
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/KeyMapping;consumeClick()Z", ordinal = 0)
    )
    private boolean gsm$protectDrop(KeyMapping key, Operation<Boolean> original) {
        if (!original.call(key)) return false;
        if (player == null || player.isSpectator() || !SlotLock.blockHotbarAction(false)) return true;
        while (key.consumeClick()) {}
        return false;
    }

    @WrapOperation(
        method = "handleKeybinds()V",
        slice = @Slice(from = @At(value = "FIELD", target = "Lnet/minecraft/client/Options;keySwapOffhand:Lnet/minecraft/client/KeyMapping;")),
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/KeyMapping;consumeClick()Z", ordinal = 0)
    )
    private boolean gsm$protectOffhandSwap(KeyMapping key, Operation<Boolean> original) {
        if (!original.call(key)) return false;
        if (player == null || player.isSpectator() || !SlotLock.blockHotbarAction(true)) return true;
        while (key.consumeClick()) {}
        return false;
    }
}
