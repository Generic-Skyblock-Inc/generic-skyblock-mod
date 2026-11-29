package dev.gsm.mixin;

import dev.gsm.core.event.EffectHooks;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.particles.ParticleOptions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ParticleEngine.class)
abstract class ParticleEngineMixin {
    @Inject(
        method = "createParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)Lnet/minecraft/client/particle/Particle;",
        at = @At("HEAD"),
        cancellable = true
    )
    private void gsm$cancelParticle(
        ParticleOptions particle, double x, double y, double z, double xSpeed, double ySpeed, double zSpeed,
        CallbackInfoReturnable<Particle> callback
    ) {
        if (EffectHooks.cancelParticle(particle, x, y, z)) callback.setReturnValue(null);
    }
}
