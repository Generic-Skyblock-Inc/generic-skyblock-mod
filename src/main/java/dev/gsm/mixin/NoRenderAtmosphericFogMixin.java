package dev.gsm.mixin;

import dev.gsm.features.general.NoRender;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.environment.AtmosphericFogEnvironment;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AtmosphericFogEnvironment.class)
abstract class NoRenderAtmosphericFogMixin {
    @Inject(method = "setupFog", at = @At("TAIL"))
    private void gsm$disableNetherFogDarkening(
        FogData fogData, Camera camera, ClientLevel level, float renderDistance, DeltaTracker deltaTracker, CallbackInfo ci
    ) {
        if (!NoRender.noNetherFogDarkening() || level.dimension() != Level.NETHER) return;
        fogData.environmentalEnd = Math.max(fogData.environmentalEnd, renderDistance);
        fogData.environmentalStart = Math.max(fogData.environmentalStart, renderDistance * 0.75f);
        fogData.skyEnd = Math.max(fogData.skyEnd, renderDistance);
    }
}
