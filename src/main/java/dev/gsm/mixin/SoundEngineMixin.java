package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.gsm.core.event.EffectHooks;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.sounds.SoundSource;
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

    @WrapOperation(
        method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)Lnet/minecraft/client/sounds/SoundEngine$PlayResult;",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/sounds/SoundEngine;calculateVolume(FLnet/minecraft/sounds/SoundSource;)F")
    )
    private float gsm$scalePlayedSoundVolume(
        SoundEngine instance, float volume, SoundSource source, Operation<Float> original, SoundInstance sound
    ) {
        return EffectHooks.scaleSoundVolume(sound, original.call(instance, volume, source));
    }

    @ModifyReturnValue(
        method = "calculateVolume(Lnet/minecraft/client/resources/sounds/SoundInstance;)F",
        at = @At("RETURN")
    )
    private float gsm$scaleActiveSoundVolume(float original, SoundInstance sound) {
        return EffectHooks.scaleSoundVolume(sound, original);
    }

    @ModifyReturnValue(
        method = "calculateVolume(FLnet/minecraft/sounds/SoundSource;)F",
        at = @At("RETURN")
    )
    private float gsm$scaleCategoryVolume(float original, float volume, SoundSource source) {
        return EffectHooks.scaleCategoryVolume(source, original);
    }
}
