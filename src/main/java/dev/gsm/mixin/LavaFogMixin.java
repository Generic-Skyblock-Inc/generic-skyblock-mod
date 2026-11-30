package dev.gsm.mixin;

import dev.gsm.features.fishing.LavaReplacementModels;
import net.minecraft.client.renderer.fog.environment.LavaFogEnvironment;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.material.FogType;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LavaFogEnvironment.class)
abstract class LavaFogMixin {
    @Inject(method = "isApplicable", at = @At("HEAD"), cancellable = true)
    private void gsm$hideReplacedLavaFog(@Nullable FogType fogType, Entity entity, CallbackInfoReturnable<Boolean> callback) {
        if (LavaReplacementModels.hidesLavaFog()) callback.setReturnValue(false);
    }
}
