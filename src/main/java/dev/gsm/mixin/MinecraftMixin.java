package dev.gsm.mixin;

import dev.gsm.features.general.SlotLock;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Slice;

@Mixin(Minecraft.class)
abstract class MinecraftMixin {
    @Redirect(
        method = "handleKeybinds()V",
        slice = @Slice(from = @At(value = "FIELD", target = "Lnet/minecraft/client/Options;keyDrop:Lnet/minecraft/client/KeyMapping;")),
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/KeyMapping;consumeClick()Z", ordinal = 0)
    )
    private boolean gsm$protectDrop(KeyMapping key) {
        if (!key.consumeClick()) return false;
        if (!SlotLock.blockHotbarAction(false)) return true;
        while (key.consumeClick()) {}
        return false;
    }

    @Redirect(
        method = "handleKeybinds()V",
        slice = @Slice(from = @At(value = "FIELD", target = "Lnet/minecraft/client/Options;keySwapOffhand:Lnet/minecraft/client/KeyMapping;")),
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/KeyMapping;consumeClick()Z", ordinal = 0)
    )
    private boolean gsm$protectOffhandSwap(KeyMapping key) {
        if (!key.consumeClick()) return false;
        if (!SlotLock.blockHotbarAction(true)) return true;
        while (key.consumeClick()) {}
        return false;
    }
}
