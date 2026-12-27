package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.Window;
import dev.gsm.features.inventory.InputTweaks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
abstract class CursorMemoryMixin {
    @Shadow @Final private Minecraft minecraft;
    @Shadow private double xpos;
    @Shadow private double ypos;
    @Shadow private boolean mouseGrabbed;
    @Unique private boolean gsm$keptPointer;
    @Unique private double gsm$pointerX;
    @Unique private double gsm$pointerY;

    @Inject(method = "grabMouse()V", at = @At("HEAD"))
    private void gsm$rememberCursor(CallbackInfo ci) {
        if (mouseGrabbed || !minecraft.isWindowActive()) return;
        Window window = minecraft.getWindow();
        gsm$keptPointer = InputTweaks.onMouseGrab(xpos, ypos, window.getScreenWidth(), window.getScreenHeight());
        gsm$pointerX = xpos;
        gsm$pointerY = ypos;
    }

    //? if >=26.3 {
    /*@WrapOperation(
        method = "grabMouse()V",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/InputConstants;grabMouse(Lcom/mojang/blaze3d/platform/Window;DD)V")
    )
    private void gsm$grabInPlace(Window window, double x, double y, Operation<Void> original) {
        if (gsm$keptPointer) original.call(window, gsm$pointerX, gsm$pointerY);
        else original.call(window, x, y);
    }

    @WrapOperation(
        method = "releaseMouse()V",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/InputConstants;releaseMouse(Lcom/mojang/blaze3d/platform/Window;DD)V")
    )
    private void gsm$restoreCursor(Window window, double x, double y, Operation<Void> original) {
        gsm$chooseCursor(window, x, y);
        original.call(window, xpos, ypos);
        if (gsm$keptPointer) original.call(window, xpos, ypos);
        gsm$keptPointer = false;
    }
    *///?} else {
    @WrapOperation(
        method = "grabMouse()V",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/InputConstants;grabOrReleaseMouse(Lcom/mojang/blaze3d/platform/Window;IDD)V")
    )
    private void gsm$grabInPlace(Window window, int mode, double x, double y, Operation<Void> original) {
        if (gsm$keptPointer) original.call(window, mode, gsm$pointerX, gsm$pointerY);
        else original.call(window, mode, x, y);
    }

    @WrapOperation(
        method = "releaseMouse()V",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/platform/InputConstants;grabOrReleaseMouse(Lcom/mojang/blaze3d/platform/Window;IDD)V")
    )
    private void gsm$restoreCursor(Window window, int mode, double x, double y, Operation<Void> original) {
        gsm$chooseCursor(window, x, y);
        original.call(window, mode, xpos, ypos);
        if (gsm$keptPointer) original.call(window, mode, xpos, ypos);
        gsm$keptPointer = false;
    }
    //?}

    @Unique
    private void gsm$chooseCursor(Window window, double centerX, double centerY) {
        double[] saved = InputTweaks.restoreCursor(minecraft.gui.screen(), window.getScreenWidth(), window.getScreenHeight());
        xpos = saved == null ? centerX : saved[0];
        ypos = saved == null ? centerY : saved[1];
    }
}
