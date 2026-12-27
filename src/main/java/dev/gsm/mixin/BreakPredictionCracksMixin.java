package dev.gsm.mixin;

import dev.gsm.features.mining.BreakPrediction;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelExtractor.class)
abstract class BreakPredictionCracksMixin {
    @Inject(method = "extractBlockDestroyAnimation", at = @At("RETURN"))
    private void gsm$hidePredictedCracks(Camera camera, LevelRenderState renderState, CallbackInfo callback) {
        BreakPrediction.filterBreakCracks(renderState.blockBreakingRenderStates);
    }
}
