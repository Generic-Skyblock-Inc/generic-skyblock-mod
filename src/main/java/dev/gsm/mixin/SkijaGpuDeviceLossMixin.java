package dev.gsm.mixin;

import com.mojang.blaze3d.GpuDeviceLossException;
import dev.gsm.ui.skija.gpu.SkijaGpu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GpuDeviceLossException.class)
abstract class SkijaGpuDeviceLossMixin {
    @Inject(method = "<init>(Ljava/lang/String;)V", at = @At("RETURN"))
    private void gsm$recordDeviceLoss(CallbackInfo ci) {
        SkijaGpu.deviceLost();
    }
}
