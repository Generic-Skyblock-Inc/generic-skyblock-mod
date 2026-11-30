package dev.gsm.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.gsm.features.general.NoRender;
import net.minecraft.client.renderer.ScreenEffectRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(ScreenEffectRenderer.class)
abstract class NoRenderScreenEffectMixin {
    @WrapMethod(method = "submitFire")
    private static void gsm$fireOverlay(
        PoseStack poseStack, SubmitNodeCollector submitNodeCollector, TextureAtlasSprite sprite, Operation<Void> original
    ) {
        if (NoRender.hidesFireOverlay()) return;
        float drop = NoRender.fireOverlayDrop();
        if (drop == 0f) {
            original.call(poseStack, submitNodeCollector, sprite);
            return;
        }
        poseStack.pushPose();
        try {
            poseStack.translate(0f, -drop, 0f);
            original.call(poseStack, submitNodeCollector, sprite);
        } finally {
            poseStack.popPose();
        }
    }
}
