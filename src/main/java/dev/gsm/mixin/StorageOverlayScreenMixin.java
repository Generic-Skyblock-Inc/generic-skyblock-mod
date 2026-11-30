package dev.gsm.mixin;

import dev.gsm.features.overlay.ContainerOverlays;
import dev.gsm.features.overlay.StorageOverlay;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractContainerScreen.class)
abstract class StorageOverlayScreenMixin {
    @Shadow protected Slot hoveredSlot;

    @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V", at = @At("HEAD"), cancellable = true)
    private void gsm$drawStorageOverlay(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo callback) {
        AbstractContainerScreen<?> screen = (AbstractContainerScreen<?>) (Object) this;
        ContainerOverlays.beginFrame(screen);
        if (StorageOverlay.renderOverlay(screen, graphics, mouseX, mouseY)) {
            hoveredSlot = null;
            callback.cancel();
        }
    }

    @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIF)V", at = @At("TAIL"))
    private void gsm$drawRestoreChip(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta, CallbackInfo callback) {
        ContainerOverlays.drawRestoreChip((AbstractContainerScreen<?>) (Object) this, graphics, mouseX, mouseY);
    }

    @Inject(method = "extractLabels(Lnet/minecraft/client/gui/GuiGraphicsExtractor;II)V", at = @At("HEAD"), cancellable = true)
    private void gsm$hideStorageLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo callback) {
        if (StorageOverlay.showsLivePage((AbstractContainerScreen<?>) (Object) this)) callback.cancel();
    }

    @Inject(method = "hasClickedOutside(DDII)Z", at = @At("HEAD"), cancellable = true)
    private void gsm$keepStorageClicksInside(double mouseX, double mouseY, int left, int top, CallbackInfoReturnable<Boolean> callback) {
        if (StorageOverlay.showsLivePage((AbstractContainerScreen<?>) (Object) this)) callback.setReturnValue(false);
    }
}
