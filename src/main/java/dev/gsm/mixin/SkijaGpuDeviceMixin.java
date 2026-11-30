package dev.gsm.mixin;

import dev.gsm.ui.skija.gpu.SkijaGpu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(com.mojang.blaze3d.systems.GpuDevice.class)
abstract class SkijaGpuDeviceMixin {
    @Inject(method = "close()V", at = @At("HEAD"))
    private void gsm$closeSkija(CallbackInfo ci) {
        SkijaGpu.closeDevice(this);
    }
}
