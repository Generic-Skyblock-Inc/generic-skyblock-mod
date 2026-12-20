package dev.gsm.mixin;

import dev.gsm.features.render.ViewmodelPreview;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiRenderer.class)
abstract class ViewmodelPreviewMixin {
    @Shadow
    @Final
    private GuiRenderState renderState;

    @Inject(method = "preparePictureInPictureState", at = @At("HEAD"))
    private void gsm$prepareViewmodelPreview(PictureInPictureRenderState picture, int guiScale, CallbackInfo callback) {
        ViewmodelPreview.prepare(picture, renderState);
    }
}
