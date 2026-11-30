package dev.gsm.mixin;

import dev.gsm.features.general.CameraTweaks;
import net.minecraft.client.CameraType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(CameraType.class)
abstract class CameraTypeCycleMixin {
    @Inject(method = "cycle", at = @At("RETURN"), cancellable = true)
    private void gsm$skipFrontCamera(CallbackInfoReturnable<CameraType> callback) {
        callback.setReturnValue(CameraTweaks.nextCameraType(callback.getReturnValue()));
    }
}
