package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.gsm.features.inventory.InputTweaks;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GuiGraphicsExtractor.class)
abstract class TooltipScrollMixin {
    @WrapOperation(
        method = "tooltip",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/gui/screens/inventory/tooltip/TooltipRenderUtil;extractTooltipBackground(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIIILnet/minecraft/resources/Identifier;)V"
        )
    )
    private void gsm$scrollTooltip(
        GuiGraphicsExtractor graphics, int x, int y, int width, int height, Identifier style, Operation<Void> original
    ) {
        float offset = InputTweaks.tooltipOffset(y, height, graphics.guiHeight());
        if (offset != 0.0F) graphics.pose().translate(0.0F, offset);
        original.call(graphics, x, y, width, height, style);
    }
}
