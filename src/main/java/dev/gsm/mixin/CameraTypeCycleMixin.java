package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.gsm.features.general.CameraTweaks;
import net.minecraft.client.CameraType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(CameraType.class)
abstract class CameraTypeCycleMixin {
    @ModifyReturnValue(method = "cycle", at = @At("RETURN"))
    private CameraType gsm$skipFrontCamera(CameraType next) {
        return CameraTweaks.nextCameraType(next);
    }
}
