package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.gsm.features.fishing.LavaReplacementModels;
import net.minecraft.client.renderer.block.FluidModel;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;

@Mixin(FluidStateModelSet.class)
abstract class FluidStateModelSetMixin {
    @Inject(method = "bake", at = @At("RETURN"))
    private static void gsm$captureWaterModel(CallbackInfoReturnable<Map<Fluid, FluidModel>> callback) {
        LavaReplacementModels.onBaked(callback.getReturnValue());
    }

    @ModifyReturnValue(method = "get", at = @At("RETURN"))
    private FluidModel gsm$replaceLava(FluidModel original, FluidState state) {
        return LavaReplacementModels.replace(state, original);
    }
}
