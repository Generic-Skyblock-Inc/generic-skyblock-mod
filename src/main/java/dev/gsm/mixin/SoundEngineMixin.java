package dev.gsm.mixin;

import dev.gsm.core.event.EffectHooks;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SoundEngine.class)
abstract class SoundEngineMixin {
    @Inject(
        method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)Lnet/minecraft/client/sounds/SoundEngine$PlayResult;",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$cancelSound(SoundInstance sound, CallbackInfoReturnable<SoundEngine.PlayResult> callback) {
        if (EffectHooks.cancelSound(sound)) callback.setReturnValue(SoundEngine.PlayResult.NOT_STARTED);
    }
}
