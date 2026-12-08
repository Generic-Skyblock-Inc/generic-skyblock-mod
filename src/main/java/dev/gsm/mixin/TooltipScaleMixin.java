package dev.gsm.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.gsm.features.inventory.InputTweaks;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Vector2ic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiGraphicsExtractor.class)
abstract class TooltipScaleMixin {
    @Inject(
        method = "tooltip",
        at = @At(value = "INVOKE", target = "Lorg/joml/Matrix3x2fStack;pushMatrix()Lorg/joml/Matrix3x2fStack;", shift = At.Shift.AFTER)
    )
    private void gsm$scaleTooltip(CallbackInfo ci, @Local Vector2ic position) {
        float scale = InputTweaks.tooltipScale();
        if (scale == 1.0F) return;
        GuiGraphicsExtractor graphics = (GuiGraphicsExtractor) (Object) this;
        graphics.pose().translate(position.x(), position.y());
        graphics.pose().scale(scale, scale);
        graphics.pose().translate(-position.x(), -position.y());
    }
}
