package dev.gsm.mixin;

import dev.gsm.features.general.Viewmodel;
import dev.gsm.features.render.SmoothTeleport;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
abstract class CameraMixin {
    @Shadow
    public abstract Vec3 position();

    @Shadow
    protected abstract void setPosition(Vec3 position);

    @Shadow
    public abstract Entity entity();

    @Shadow
    public abstract boolean isDetached();

    @Shadow
    private float eyeHeight;

    @Shadow
    private float eyeHeightOld;

    @Inject(method = "tick()V", at = @At("TAIL"))
    private void gsm$fastCrouch(CallbackInfo callback) {
        if (!Viewmodel.usesFastCrouch()) return;
        Entity current = entity();
        if (current != null && current == Minecraft.getInstance().player) {
            eyeHeight = current.getEyeHeight();
            eyeHeightOld = eyeHeight;
        }
    }

    @Inject(method = "alignWithEntity(F)V", at = @At("TAIL"))
    private void gsm$smoothTeleport(float partialTick, CallbackInfo callback) {
        if (isDetached() || entity() != Minecraft.getInstance().player) return;
        Vec3 position = position();
        Vec3 smoothed = SmoothTeleport.cameraOffset(position);
        if (smoothed != position) setPosition(smoothed);
    }
}
