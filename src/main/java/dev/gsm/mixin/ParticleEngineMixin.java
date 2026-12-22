package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import dev.gsm.core.event.EffectHooks;
import dev.gsm.features.render.NoRender;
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
        at = @At("HEAD")
    )
    private void gsm$checkParticle(
        ParticleOptions particle, double x, double y, double z, double xSpeed, double ySpeed, double zSpeed,
        CallbackInfoReturnable<Particle> callback, @Share("hidden") LocalBooleanRef hidden
    ) {
        hidden.set(EffectHooks.cancelParticle(particle, x, y, z) || NoRender.hidesParticle(particle.getType()));
    }

    @WrapWithCondition(
        method = "createParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)Lnet/minecraft/client/particle/Particle;",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/particle/ParticleEngine;add(Lnet/minecraft/client/particle/Particle;)V")
    )
    private boolean gsm$addParticle(ParticleEngine engine, Particle created, @Share("hidden") LocalBooleanRef hidden) {
        return !hidden.get();
    }
}
