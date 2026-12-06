package dev.gsm.mixin;

import com.mojang.brigadier.suggestion.Suggestion;
import dev.gsm.command.CommandDescriptionOverlay;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.renderer.Rect2i;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CommandSuggestions.SuggestionsList.class)
abstract class CommandDescriptionMixin {
    @Shadow
    @Final
    private Rect2i rect;

    @Shadow
    @Final
    private List<Suggestion> suggestionList;

    @Shadow
    private int offset;

    @Shadow
    private int current;

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void gsm$describeSelected(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
        CommandDescriptionOverlay.extract(
            graphics, rect, current - offset, suggestionList.get(current).getTooltip(), mouseX, mouseY
        );
    }
}
