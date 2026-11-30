package dev.gsm.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import dev.gsm.features.general.InputTweaks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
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
    @Unique private boolean gsm$releasing;

    @Inject(method = "grabMouse()V", at = @At("HEAD"))
    private void gsm$rememberCursor(CallbackInfo ci) {
        if (mouseGrabbed || !minecraft.isWindowActive()) return;
        Window window = minecraft.getWindow();
        boolean leavingContainer = minecraft.gui.screen() instanceof AbstractContainerScreen<?>;
        InputTweaks.onMouseGrab(xpos, ypos, window.getScreenWidth(), window.getScreenHeight(), leavingContainer);
    }

    @Inject(method = "releaseMouse()V", at = @At("HEAD"))
    private void gsm$beforeRelease(CallbackInfo ci) {
        gsm$releasing = mouseGrabbed;
    }

    @Inject(method = "releaseMouse()V", at = @At("TAIL"))
    private void gsm$restoreCursor(CallbackInfo ci) {
        if (!gsm$releasing) return;
        gsm$releasing = false;
        Window window = minecraft.getWindow();
        double[] saved = InputTweaks.restoreCursor(window.getScreenWidth(), window.getScreenHeight());
        if (saved == null) return;
        xpos = saved[0];
        ypos = saved[1];
        //? if >=26.3 {
        /*InputConstants.releaseMouse(window, xpos, ypos);
        *///?} else {
        InputConstants.grabOrReleaseMouse(window, InputConstants.CURSOR_NORMAL, xpos, ypos);
        //?}
    }
}
