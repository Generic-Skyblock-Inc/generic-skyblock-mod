package dev.gsm.mixin;

import dev.gsm.features.render.TexturepackRemover;
import net.minecraft.client.gui.screens.inventory.tooltip.TooltipRenderUtil;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(TooltipRenderUtil.class)
abstract class TexturepackRemoverTooltipMixin {
    @ModifyVariable(method = {"getBackgroundSprite", "getFrameSprite"}, at = @At("HEAD"), argsOnly = true)
    private static Identifier gsm$vanillaTooltip(Identifier style) {
        return TexturepackRemover.tooltipStyle(style);
    }
}
