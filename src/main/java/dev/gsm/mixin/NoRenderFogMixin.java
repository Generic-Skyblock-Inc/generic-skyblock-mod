package dev.gsm.mixin;

import dev.gsm.features.general.NoRender;
import net.minecraft.client.renderer.fog.environment.BlindnessFogEnvironment;
import net.minecraft.client.renderer.fog.environment.DarknessFogEnvironment;
import net.minecraft.client.renderer.fog.environment.MobEffectFogEnvironment;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.material.FogType;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(MobEffectFogEnvironment.class)
abstract class NoRenderFogMixin {
    @Inject(method = "isApplicable", at = @At("HEAD"), cancellable = true)
    private void gsm$hideEffectFog(@Nullable FogType fogType, Entity entity, CallbackInfoReturnable<Boolean> callback) {
        Object environment = this;
        boolean hidden = (environment instanceof BlindnessFogEnvironment && NoRender.hidesBlindness())
            || (environment instanceof DarknessFogEnvironment && NoRender.hidesDarkness());
        if (hidden) callback.setReturnValue(false);
    }
}
