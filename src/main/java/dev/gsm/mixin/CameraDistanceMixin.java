package dev.gsm.mixin;

import dev.gsm.features.general.ClientTweaks;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Camera.class)
abstract class CameraDistanceMixin {
    @ModifyVariable(method = "getMaxZoom", at = @At("HEAD"), argsOnly = true)
    private float gsm$thirdPersonDistance(float distance) {
        return ClientTweaks.cameraDistance(distance);
    }
}
