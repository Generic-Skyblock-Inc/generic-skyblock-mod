package dev.gsm.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.gsm.features.general.InputTweaks;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import org.joml.Vector2ic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiGraphicsExtractor.class)
abstract class TooltipScrollMixin {
    @Inject(
        method = "tooltip",
        at = @At(value = "INVOKE", target = "Lorg/joml/Matrix3x2fStack;pushMatrix()Lorg/joml/Matrix3x2fStack;", shift = At.Shift.AFTER)
    )
    private void gsm$scrollTooltip(
        CallbackInfo ci,
        @Local(argsOnly = true) Font font,
        @Local(argsOnly = true) List<ClientTooltipComponent> lines,
        @Local Vector2ic position
    ) {
        GuiGraphicsExtractor graphics = (GuiGraphicsExtractor) (Object) this;
        int offset = InputTweaks.tooltipOffset(font, lines, position.y(), graphics.guiHeight());
        if (offset != 0) graphics.pose().translate(0.0F, (float) offset);
    }
}
