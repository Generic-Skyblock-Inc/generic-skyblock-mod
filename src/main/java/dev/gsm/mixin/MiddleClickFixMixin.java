package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.gsm.features.inventory.InputTweaks;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AbstractContainerScreen.class)
abstract class MiddleClickFixMixin {
    @ModifyExpressionValue(
        method = "mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;hasInfiniteMaterials()Z")
    )
    private boolean gsm$middleClickFix(boolean original) {
        return original || InputTweaks.allowMiddleClick((AbstractContainerScreen<?>) (Object) this);
    }
}
