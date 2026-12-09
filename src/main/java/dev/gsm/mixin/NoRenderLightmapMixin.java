package dev.gsm.mixin;

import dev.gsm.features.render.Fullbright;
import dev.gsm.features.render.NoRender;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LightmapRenderStateExtractor.class)
abstract class NoRenderLightmapMixin {
    @Inject(method = "extract", at = @At("TAIL"))
    private void gsm$adjustLightmap(LightmapRenderState renderState, float partialTicks, CallbackInfo callback) {
        if (!renderState.needsUpdate) return;
        if (NoRender.hidesDarkness()) {
            renderState.darknessEffectScale = 0f;
            renderState.brightness = Minecraft.getInstance().options.gamma().get().floatValue();
        }
        if (Fullbright.lightsAmbient()) renderState.ambientColor = LightmapRenderStateExtractor.WHITE;
        if (Fullbright.boostsGamma()) renderState.brightness = Fullbright.GAMMA_BRIGHTNESS;
    }
}
