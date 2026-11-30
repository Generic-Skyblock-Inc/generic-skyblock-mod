package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.gsm.features.general.NoRender;
import net.minecraft.client.renderer.fog.environment.WaterFogEnvironment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(WaterFogEnvironment.class)
abstract class NoRenderWaterFogMixin {
    @ModifyExpressionValue(
        method = "setupFog",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;getWaterVision()F")
    )
    private float gsm$instantWaterFog(float waterVision) {
        return NoRender.instantWaterFog() ? 1f : waterVision;
    }
}
